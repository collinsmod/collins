package org.sawiq.collins.client.resolve;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.sawiq.collins.client.media.MediaException;

/**
 * Picks the first resolver that accepts a URL and runs it in the background.
 *
 * <p>At most three resolutions run at once. Identical URLs share one in-flight request, and results are cached
 * for a few minutes (never past their own expiry), so a wall of screens showing the same link resolves it once.
 */
public final class ResolverChain implements AutoCloseable {

    private static final int MAX_CACHED = 64;
    private static final long CACHE_TTL_MS = 5 * 60_000;
    private static final int MAX_PARALLEL = 3;

    private record Cached(ResolvedMedia media, long expiresAtMs) {
    }

    private final List<MediaResolver> resolvers;
    private final HttpFetcher http;
    private final LongSupplier clock;
    private final ExecutorService executor;
    private final Map<String, CompletableFuture<ResolvedMedia>> inFlight = new LinkedHashMap<>();
    private final Map<String, Cached> cache = new LinkedHashMap<>(16, 0.75f, true);

    public ResolverChain(List<MediaResolver> resolvers, HttpFetcher http, LongSupplier clock) {
        this.resolvers = List.copyOf(resolvers);
        this.http = http;
        this.clock = clock;
        ThreadPoolExecutor pool = new ThreadPoolExecutor(MAX_PARALLEL, MAX_PARALLEL, 30, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(256), runnable -> {
                    Thread thread = new Thread(runnable, "Collins-Resolver");
                    thread.setDaemon(true);
                    return thread;
                });
        pool.allowCoreThreadTimeOut(true);
        this.executor = pool;
    }

    public CompletableFuture<ResolvedMedia> resolve(String url) {
        long now = clock.getAsLong();
        synchronized (this) {
            Cached cached = cache.get(url);
            if (cached != null && cached.expiresAtMs() > now) {
                return CompletableFuture.completedFuture(cached.media());
            }
            CompletableFuture<ResolvedMedia> running = inFlight.get(url);
            if (running != null) {
                return running;
            }
            CompletableFuture<ResolvedMedia> future = CompletableFuture.supplyAsync(() -> resolveNow(url), executor);
            inFlight.put(url, future);
            future.whenComplete((media, error) -> finish(url, media));
            return future;
        }
    }

    /** Platform id of the resolver that handles {@code url}, empty for links no resolver takes. */
    public String platformFor(String url) {
        try {
            URI uri = new URI(url);
            return resolvers.stream().filter(r -> r.canResolve(uri)).findFirst().map(MediaResolver::platform).orElse("");
        } catch (URISyntaxException e) {
            return "";
        }
    }

    /** Forgets a cached result, for example after its URLs stopped working. */
    public synchronized void invalidate(String url) {
        cache.remove(url);
    }

    private synchronized void finish(String url, ResolvedMedia media) {
        inFlight.remove(url);
        if (media == null) {
            return;
        }
        long expiry = clock.getAsLong() + CACHE_TTL_MS;
        if (media.expiresAtMs() > 0) {
            expiry = Math.min(expiry, media.expiresAtMs() - 30_000);
        }
        cache.put(url, new Cached(media, expiry));
        Iterator<String> eldest = cache.keySet().iterator();
        while (cache.size() > MAX_CACHED && eldest.hasNext()) {
            eldest.next();
            eldest.remove();
        }
    }

    private ResolvedMedia resolveNow(String url) {
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw new CompletionException(new MediaException("Malformed link"));
        }
        for (MediaResolver resolver : resolvers) {
            if (resolver.canResolve(uri)) {
                try {
                    return resolver.resolve(uri, http);
                } catch (MediaException e) {
                    throw new CompletionException(e);
                }
            }
        }
        throw new CompletionException(new MediaException("No resolver accepts this link"));
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
