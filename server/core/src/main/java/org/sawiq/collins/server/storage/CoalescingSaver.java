package org.sawiq.collins.server.storage;

import java.io.IOException;
import java.util.Collection;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.server.platform.ServerLog;

/**
 * Batches bursts of changes into one write on a background thread.
 *
 * <p>{@link #markDirty()} is cheap and safe from any thread, including region threads on Folia. The snapshot
 * is taken when the write starts, so it always contains the latest state.
 */
public final class CoalescingSaver implements AutoCloseable {

    private static final long RETRY_DELAY_MS = 30_000;

    private final ScreenRepository repository;
    private final Supplier<Collection<Screen>> snapshot;
    private final ServerLog log;
    private final long delayMs;
    private final ScheduledExecutorService executor;
    private final AtomicBoolean scheduled = new AtomicBoolean();

    public CoalescingSaver(ScreenRepository repository, Supplier<Collection<Screen>> snapshot, ServerLog log, long delayMs) {
        this.repository = repository;
        this.snapshot = snapshot;
        this.log = log;
        this.delayMs = delayMs;
        this.executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "Collins-Storage");
            thread.setDaemon(true);
            return thread;
        });
    }

    public void markDirty() {
        scheduleWrite(delayMs);
    }

    private void scheduleWrite(long delay) {
        if (!scheduled.compareAndSet(false, true)) {
            return;
        }
        try {
            executor.schedule(this::writeNow, delay, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            // Shutting down: close() writes the final state itself.
            scheduled.set(false);
        }
    }

    private void writeNow() {
        scheduled.set(false);
        try {
            repository.saveAll(snapshot.get());
        } catch (IOException | RuntimeException e) {
            log.error("Could not save Collins screens; trying again in " + RETRY_DELAY_MS / 1000 + " s", e);
            // A full disk or a locked file usually clears up; waiting for the next change could take hours.
            scheduleWrite(RETRY_DELAY_MS);
        }
    }

    /** Writes pending changes synchronously and stops the background thread; call on shutdown. */
    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try {
            repository.saveAll(snapshot.get());
        } catch (IOException | RuntimeException e) {
            log.error("Could not save Collins screens on shutdown", e);
        }
    }
}
