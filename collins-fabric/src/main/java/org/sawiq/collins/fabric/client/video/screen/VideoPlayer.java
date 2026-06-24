package org.sawiq.collins.fabric.client.video.screen;

import org.sawiq.collins.fabric.client.video.decode.AbrController;
import org.sawiq.collins.fabric.client.video.decode.FFmpegOptions;
import org.sawiq.collins.fabric.client.video.decode.HwAccelBackend;
import org.sawiq.collins.fabric.client.video.decode.ProgressiveDownloadStream;
import org.sawiq.collins.fabric.client.video.decode.SeekOptimizer;
import org.sawiq.collins.fabric.client.video.decode.VideoAudioPlayer;
import org.sawiq.collins.fabric.client.video.source.HlsVariantPicker;
import org.sawiq.collins.fabric.client.video.source.StreamPolicy;
import org.sawiq.collins.fabric.client.video.source.UrlResolver;
import org.sawiq.collins.fabric.client.video.source.VideoCache;
import org.sawiq.collins.fabric.client.video.source.YouTubeQuality;
import org.sawiq.collins.fabric.client.video.source.YouTubeResolver;
import org.sawiq.collins.fabric.client.video.util.VideoSizeUtil;

import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.FFmpegLogCallback;
import org.bytedeco.javacv.Frame;
import org.bytedeco.ffmpeg.global.avutil;
import net.fabricmc.loader.api.FabricLoader;
import org.sawiq.collins.fabric.client.config.CollinsClientConfig;

import javax.sound.sampled.LineUnavailableException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.locks.LockSupport;

public final class VideoPlayer {

    /**
     * Преобразует путь в формат, который FFmpeg может прочитать.
     * Кэш теперь размещается в папке без кириллицы, поэтому просто возвращаем путь.
     */
    private static String toFFmpegPath(String path) {
        return path;
    }


    public static final boolean DEBUG = false;

    private static void dbg(String msg) {
        if (!DEBUG) return;
        try {
            System.out.println("[CollinsVideo] " + msg);
        } catch (Exception ignored) {
        }
    }

    private static int parseFfmpegLevel(String value) {
        if (value == null) return avutil.AV_LOG_ERROR;
        return switch (value.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "quiet" -> avutil.AV_LOG_QUIET;
            case "panic" -> avutil.AV_LOG_PANIC;
            case "fatal" -> avutil.AV_LOG_FATAL;
            case "warning", "warn" -> avutil.AV_LOG_WARNING;
            case "info" -> avutil.AV_LOG_INFO;
            case "verbose" -> avutil.AV_LOG_VERBOSE;
            case "debug" -> avutil.AV_LOG_DEBUG;
            case "trace" -> avutil.AV_LOG_TRACE;
            default -> avutil.AV_LOG_ERROR;
        };
    }

    static {
        try {
            // AV_LOG_ERROR (not WARNING): Twitch's live HLS uses CMAF fmp4
            // segments that each carry their own MOOV, which makes FFmpeg's
            // mov demuxer print a "Found duplicated MOOV Atom. Skipped it"
            // warning on every segment - roughly every 2-4 s for the whole
            // stream. The warning is harmless ("Skipped it" is the demuxer
            // doing the right thing) and we'd otherwise spam Minecraft's
            // log forever. Real failures (HTTP 4xx/5xx, decoder errors, HLS
            // open failures) still log because they're at AV_LOG_ERROR.
            // Override at runtime with -Dcollins.video.ffmpeg_loglevel=warning
            // if you need to debug a stream issue.
            int level = parseFfmpegLevel(System.getProperty(
                "collins.video.ffmpeg_loglevel", "error"));
            avutil.av_log_set_level(level);
            // av_log_set_level alone only sets the threshold; FFmpeg's native
            // logger still writes to stderr which Minecraft's logger does not
            // capture. Routing through FFmpegLogCallback funnels the lines
            // through Java logging so we actually see HTTP 403, HLS reload
            // failures, etc.
            FFmpegLogCallback.set();
        } catch (Throwable ignored) {
        }

        try {
            if (CookieHandler.getDefault() == null) {
                CookieHandler.setDefault(new CookieManager());
            }
        } catch (Throwable ignored) {
        }
    }

    public interface FrameSink {
        void initVideo(int videoW, int videoH, int targetW, int targetH, double fps);

        void onFrame(int[] argb, int w, int h, long timestampUs);

        /** I420 YUV frame callback — used when GPU-side YUV-to-RGB conversion is enabled. */
        default void onFrameYuv(byte[] y, byte[] u, byte[] v, int w, int h, long timestampUs) {
        }

        void onStop();

        default void onPlaybackClockStart(long wallStartNs) {
        }

        default void onDuration(long durationMs) {
        }

        default void onEnded(long durationMs) {
        }

        default void onLiveStatus(boolean live) {
        }

        /** Вызывается когда начинается скачивание тяжёлого видео */
        default void onDownloadStart(String message) {
        }

        /** Вызывается с прогрессом скачивания (0-100) */
        default void onDownloadProgress(int percent, long downloadedMb, long totalMb) {
        }

        /** Вызывается когда скачивание завершено */
        default void onDownloadComplete() {
        }

        /** Вызывается когда видео было скачано в кэш (для предложения удаления) */
        default void onCachedFileUsed(String cachedFilePath, long fileSizeBytes) {
        }

        /** true если буфер ещё не полон (декодер может продолжать) */
        default boolean canAcceptFrame() {
            return true;
        }

        /** Получить свободный буфер из пула (или null если пул пуст) */
        default int[] borrowBuffer() {
            return null;
        }

        /** Вернуть буфер в пул после использования */
        default void returnBuffer(int[] buf) {
        }

        // --- YUV buffer pool (I420) ---

        /** Borrow a triple of byte buffers [Y, U, V] from the YUV pool, or null. */
        default byte[][] borrowYuvBuffers() {
            return null;
        }

        /** Return a triple of byte buffers [Y, U, V] to the YUV pool. */
        default void returnYuvBuffers(byte[][] yuv) {
        }

        /** true когда буфер видео готов (можно начинать аудио) */
        default boolean isBufferReady() {
            return true;
        }
    }

    private final FrameSink sink;

    private volatile boolean running;
    public volatile long sessionId; // Р ЈР ЅР ёР єР В°Р В»ьР ЅСвЂ№Р в„– ID сР ВµссР ёР ё Р Т‘Р В»я Р В·Р В°СвЂ°Р ёСвЂљСвЂ№ Р ѕСвЂљ Р Т‘уР В±Р В»Р ёрР ѕР ІР В°Р ЅР ёя
    private Thread thread;
    /**
     * Reference to the currently-active grabber so that {@link #stop()} can
     * forcibly close it. {@code FFmpegFrameGrabber.grab()} blocks in native
     * code and does NOT honor {@link Thread#interrupt()}; without an explicit
     * close, a stuck HLS demuxer (e.g. flooding HTTP 403s) keeps running long
     * after the user stops playback.
     */
    private volatile FFmpegFrameGrabber activeGrabber;

    private volatile long startPosMs = 0;
    private volatile float gain = 1.0f;
    private volatile VideoAudioPlayer currentAudio;
    private volatile long startRequestEpochMs = 0;

    // ── Streaming retry state ────────────────────────────────────────────
    // When StreamPolicy allows direct HTTP streaming, these fields record
    // the original URL + probe result so that if FFmpeg's meta probe fails,
    // we can fall back to the disk-cache path without re-probing.
    private boolean streamingAttempted = false;
    private String streamingOriginalUrl = null;
    private UrlResolver.ProbeResult streamingProbeResult = null;
    private String streamingCtLower = null;

    // ── Progressive download state ───────────────────────────────────────
    // When StreamPolicy selects PROGRESSIVE mode, this stream tees HTTP
    // bytes to a cache file while piping them to FFmpeg. The stream stays
    // alive across both the meta probe and the decode loop — it is closed
    // only when playback ends or the grabber is stopped.
    private ProgressiveDownloadStream progressiveStream = null;

    // ── Adaptive bitrate state ───────────────────────────────────────
    // Tracks frame-grab latency during HLS playback and triggers
    // mid-stream quality switches when the network can't sustain the
    // current variant.
    private AbrController abrController = null;
    private String hlsMasterUrl = null;
    // The variant URL currently being played (set after variant selection).
    // Used for mid-stream switches — we restart the grabber with a new URL.
    private volatile String currentVariantUrl = null;
    // Set by the decode loop when ABR wants to switch variants.
    // Checked by the outer playOnce loop to restart the grabber.
    private volatile boolean abrSwitchRequested = false;

    private record CachedMeta(String resolvedUrl, boolean forceMp4Demuxer, int videoW, int videoH, double fps, long durationMs, long cachedAtMs) {
    }

    /**
     * Resolved-URL metadata cache. Bounded LRU (max {@value #META_CACHE_MAX}
     * entries) so a long Minecraft session that plays hundreds of videos
     * cannot grow this map indefinitely; entries also expire after
     * {@link #META_TTL_MS}.
     */
    private static final int META_CACHE_MAX = 64;
    @SuppressWarnings("serial")
    private static final java.util.Map<String, CachedMeta> META_CACHE =
        java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<String, CachedMeta>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, CachedMeta> eldest) {
                    return size() > META_CACHE_MAX;
                }
            });
    private static final long META_TTL_MS = 15L * 60L * 1000L;

    public boolean isRunning() {
        return running && thread != null && thread.isAlive();
    }

    private static String buildMetaCacheKey(String originalUrl, int preferredYoutubeHeight) {
        if (originalUrl == null || originalUrl.isBlank()) {
            return "";
        }
        if (!YouTubeResolver.isSupportedPlatformUrl(originalUrl)) {
            return originalUrl;
        }
        return originalUrl + "::q=" + Math.max(0, preferredYoutubeHeight);
    }

    public VideoPlayer(FrameSink sink) {
        this.sink = sink;
    }

    public void start(String url, int blocksW, int blocksH, boolean loop) {
        start(url, blocksW, blocksH, loop, 0L, 1.0f, YouTubeQuality.DEFAULT);
    }

    public void start(String url, int blocksW, int blocksH, boolean loop, long startPosMs, float gain) {
        start(url, blocksW, blocksH, loop, startPosMs, gain, YouTubeQuality.DEFAULT);
    }

    public void start(String url, int blocksW, int blocksH, boolean loop, long startPosMs, float gain, int preferredYoutubeHeight) {
        stop(); // Остановка старого потока

        this.startPosMs = Math.max(0L, startPosMs);
        this.gain = Math.max(0f, gain);
        this.startRequestEpochMs = System.currentTimeMillis();

        // Reset ABR state for the new session
        this.abrController = null;
        this.hlsMasterUrl = null;
        this.currentVariantUrl = null;
        this.abrSwitchRequested = false;

        // Уникальный ID сессии для защиты от дублирования
        final long mySessionId = System.nanoTime();
        this.sessionId = mySessionId;

        final String urlFinal = url;
        final int targetYoutubeHeight = Math.max(360, Math.min(2160, preferredYoutubeHeight));

        running = true;
        thread = new Thread(() -> runLoop(urlFinal, blocksW, blocksH, loop, targetYoutubeHeight, mySessionId), "Collins-VideoPlayer");
        thread.setDaemon(true);
        thread.setPriority(Thread.MAX_PRIORITY); // высокий приоритет для уменьшения GC пауз
        thread.start();
    }

    public void setGain(float gain) {
        float g = Math.max(0f, gain);
        this.gain = g;

        VideoAudioPlayer a = currentAudio;
        if (a != null) a.setGain(g);
    }

    public void stop() {
        running = false;
        sessionId = 0;

        // Shut the audio line down BEFORE waiting for the playback thread.
        // javax.sound.sampled lines are documented thread-safe and
        // line.stop()/flush()/close() takes effect instantly, while the
        // FFmpeg grab thread can be stuck for up to ~6s on a hung HLS
        // socket. If we waited for the join first the user would hear
        // up to 6 seconds (per screen) of buffered audio after disconnect
        // -- which is exactly the symptom reported when leaving a server
        // mid-playback.
        VideoAudioPlayer a = currentAudio;
        if (a != null) a.shutdownNow();
        currentAudio = null;

        // Kill any in-flight yt-dlp / ffmpeg subprocesses BEFORE waiting
        // on the playback thread. Without this, stopping a video while
        // its on-disk cache is still being downloaded leaves yt-dlp
        // running for up to 30 minutes (its waitFor timeout) - the
        // playback thread is stuck in BufferedReader.readLine() on the
        // process pipe, which java.lang.Thread#interrupt does not unblock
        // on most JDKs. Force-killing the child closes the pipe, the
        // reader returns null, and the thread exits its loop within ms.
        YouTubeResolver.cancelActiveDownloads();

        // We deliberately DO NOT call grabber.stop()/close() from this
        // (caller's) thread. FFmpegFrameGrabber buffers native AVFrame
        // memory that the playback thread may be reading from RIGHT NOW
        // (Pointer.get()/asBuffer() bulk copies via JavaCPP). Closing the
        // grabber from another thread frees that memory mid-copy and the
        // JVM SIGSEGVs at jlong_disjoint_arraycopy.
        //
        // Instead we just signal `running = false` and rely on:
        //   1. The playback thread's `while (running)` check between grabs.
        //   2. FFmpeg's `rw_timeout` (5s for live) which unblocks any
        //      stuck native I/O so grab() returns null/throws.
        //   3. The try-with-resources in playOnce() which closes the
        //      grabber from the SAME thread that owns it - safe.
        Thread t = thread;
        thread = null;
        activeGrabber = null;
        if (t != null && t != Thread.currentThread()) {
            t.interrupt();
            // IMPORTANT: do NOT join() here. stop() runs on the render
            // thread (packet handlers / tickPlayback / applySync), while
            // the playback thread can be stuck in native FFmpeg I/O for up
            // to rw_timeout (~5s). The old synchronous join(6_000) froze
            // the game client for several seconds on every /collins stop
            // and /collins start. The old thread is reaped on a background
            // daemon instead; every playback loop is guarded by `running`
            // AND the per-session `sessionId` check, so a new session
            // started right after this call can never be fed frames by the
            // dying one.
            Thread reaper = new Thread(() -> {
                try {
                    t.join(10_000);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }, "Collins-VideoStopReaper");
            reaper.setDaemon(true);
            reaper.start();
        }
    }

    private void runLoop(String url, int blocksW, int blocksH, boolean loop, int preferredYoutubeHeight, long mySessionId) {
        // Проверяем что это наша сессия
        if (sessionId != mySessionId) {
            dbg("runLoop: session mismatch, exiting");
            return;
        }

        try {
            boolean first = true;
            int failStreak = 0;
            // Hard cap to prevent infinite "preparing" UI when a stream cannot be resolved
            // (e.g. yt-dlp consistently failing because gql.twitch.tv is blocked).
            final int MAX_FAIL_STREAK = 6;
            while (running && sessionId == mySessionId) {
                long seekMs = first ? startPosMs : 0L;
                long requestEpochMs = first ? startRequestEpochMs : 0L;
                first = false;

                // After an ABR switch, use the new variant URL instead of the original.
                String effectiveUrl = (currentVariantUrl != null) ? currentVariantUrl : url;

                boolean ok = playOnce(effectiveUrl, blocksW, blocksH, seekMs, requestEpochMs, preferredYoutubeHeight, mySessionId);
                if (!ok) {
                    failStreak++;
                    if (!loop) break;
                    if (failStreak >= MAX_FAIL_STREAK) {
                        dbg("runLoop: hit MAX_FAIL_STREAK=" + MAX_FAIL_STREAK + ", giving up to avoid infinite preparing");
                        // Make sure UI exits the "preparing" state so the user sees the playback stopped.
                        try { sink.onDownloadComplete(); } catch (Exception ignored) {}
                        break;
                    }

                    long backoffMs;
                    if (failStreak <= 1) backoffMs = 500L;
                    else if (failStreak == 2) backoffMs = 1000L;
                    else if (failStreak == 3) backoffMs = 2000L;
                    else if (failStreak == 4) backoffMs = 4000L;
                    else backoffMs = 8000L;

                    dbg("runLoop: playOnce failed; backoffMs=" + backoffMs + " failStreak=" + failStreak);
                    LockSupport.parkNanos(backoffMs * 1_000_000L);
                    continue;
                }
                failStreak = 0;

                // playOnce вернул true — видео успешно закончилось
                // Не перезапускаем — VideoScreen решит нужно ли перезапускать
                dbg("runLoop: playOnce completed successfully, exiting loop");
                break;
            }
        } finally {
            // Очищаем только если это наша сессия
            if (sessionId == mySessionId) {
                currentAudio = null;
                sink.onStop();
            }
        }
    }

    private boolean playOnce(String url, int blocksW, int blocksH, long seekMs, long requestEpochMs, int preferredYoutubeHeight, long mySessionId) {
        // Проверка сессии в начале
        if (sessionId != mySessionId || !running) {
            dbg("playOnce: session mismatch or stopped, aborting");
            return false;
        }

        String originalUrl = UrlResolver.stripFragment(url);
        url = originalUrl;

        // Reset streaming retry state for this playback attempt
        streamingAttempted = false;
        streamingOriginalUrl = null;
        streamingProbeResult = null;
        streamingCtLower = null;

        // Close any leftover progressive stream from a previous session
        if (progressiveStream != null) {
            try { progressiveStream.abandonDownload(); } catch (Exception ignored) {}
            progressiveStream = null;
        }

        dbg("playOnce: originalUrl=" + originalUrl + " blocks=" + blocksW + "x" + blocksH + " seekMs=" + seekMs);

        boolean resolvedPlatformLive = false;
        boolean skipPlatformCaching = false;
        sink.onLiveStatus(false);

        // YouTube/Twitch URL resolution
        if (YouTubeResolver.isSupportedPlatformUrl(originalUrl)) {
            dbg("playOnce: detected platform URL, resolving...");
            // Platform-aware preparing message. VideoScreen#onDownloadStart
            // parses the middle token (youtube/rutube/vk) to decide which
            // user-facing label to render in the HUD and screen overlay.
            // The same token is reused for the yt-dlp bootstrap phase so
            // the label does not flip to "YouTube" when the user is loading
            // a VK/RuTube video on a fresh install.
            String platformToken;
            if (YouTubeResolver.isYouTubeUrl(originalUrl)) {
                platformToken = "youtube";
            } else if (YouTubeResolver.isRuTubeUrl(originalUrl)) {
                platformToken = "rutube";
            } else if (YouTubeResolver.isVKUrl(originalUrl)) {
                platformToken = "vk";
            } else {
                platformToken = "";
            }
            String prepareKey = platformToken.isEmpty()
                    ? "collins.video.preparing"
                    : "collins.video." + platformToken + "_preparing";
            sink.onDownloadStart(prepareKey);
            YouTubeResolver.YouTubeResult ytResult = YouTubeResolver.resolve(originalUrl, preferredYoutubeHeight, sink);
            
            if (sessionId != mySessionId || !running) {
                dbg("playOnce: session changed during YouTube resolution, aborting");
                return false;
            }
            
            if (ytResult.needsDownload() && !YouTubeResolver.isYtdlpAvailable()) {
                dbg("playOnce: yt-dlp not available, starting download...");
                String ytdlpKey = platformToken.isEmpty()
                        ? "collins.video.ytdlp_downloading"
                        : "collins.video." + platformToken + "_ytdlp_downloading";
                sink.onDownloadStart(ytdlpKey);
                sink.onDownloadProgress(0, 0, 0);
                YouTubeResolver.downloadYtdlpAsync();
                
                // Wait for yt-dlp download with progress updates
                int maxWait = 120; // 2 minutes max
                int waited = 0;
                while (YouTubeResolver.isDownloading() && waited < maxWait) {
                    if (sessionId != mySessionId || !running) return false;
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                    waited++;
                    int progress = YouTubeResolver.getDownloadProgress();
                    sink.onDownloadProgress(progress, 0, 0);
                    dbg("playOnce: waiting for yt-dlp download... " + progress + "%");
                }
                
                // Retry resolution after download
                ytResult = YouTubeResolver.resolve(originalUrl, preferredYoutubeHeight, sink);
            }
            
            if (!ytResult.isSuccess()) {
                dbg("playOnce: YouTube resolution failed: " + ytResult.error());
                sink.onDownloadComplete();
                return false;
            }
            
            url = ytResult.directUrl();
            resolvedPlatformLive = ytResult.live();
            skipPlatformCaching = ytResult.live() || YouTubeResolver.isTwitchUrl(originalUrl);
            sink.onLiveStatus(resolvedPlatformLive);
            dbg("playOnce: YouTube resolved to: " + url.substring(0, Math.min(100, url.length())) + "...");
            sink.onDownloadComplete();
            
            // Отправляем duration от yt-dlp на сервер (FFmpeg часто не получает duration из YouTube стримов)
            if (ytResult.durationMs() > 0) {
                dbg("playOnce: YouTube duration from yt-dlp: " + (ytResult.durationMs() / 1000) + "s");
                sink.onDuration(ytResult.durationMs());
            }
        }

        boolean forceMp4Demuxer = false;

        int videoW = 0;
        int videoH = 0;
        double fps = 0;
        long durationMs = 0;

        String metaCacheKey = buildMetaCacheKey(originalUrl, preferredYoutubeHeight);
        CachedMeta cached = skipPlatformCaching ? null : META_CACHE.get(metaCacheKey);
        if (cached != null && (System.currentTimeMillis() - cached.cachedAtMs()) <= META_TTL_MS) {
            String cachedResolved = cached.resolvedUrl();
            if (cachedResolved != null && !cachedResolved.isBlank()) {
                if (cachedResolved.startsWith("http://") || cachedResolved.startsWith("https://")) {
                    url = cachedResolved;
                } else {
                    try {
                        Path p = Path.of(cachedResolved);
                        if (Files.isRegularFile(p)) {
                            url = toFFmpegPath(cachedResolved);
                            // Уведомляем о использовании кэшированного файла
                            try {
                                long fileSize = Files.size(p);
                                sink.onCachedFileUsed(cachedResolved, fileSize);
                                dbg("playOnce: using meta-cached local file, notified sink: " + cachedResolved);
                            } catch (Exception ignored) {}
                        } else {
                            cached = null;
                        }
                    } catch (Exception e) {
                        cached = null;
                    }
                }
            }
        }

        if (cached != null) {
            forceMp4Demuxer = cached.forceMp4Demuxer();
            videoW = cached.videoW();
            videoH = cached.videoH();
            fps = cached.fps();
            durationMs = cached.durationMs();
        } else {
            boolean isHttpUrl = url.startsWith("http://") || url.startsWith("https://");
            if (isHttpUrl) {
                if (skipPlatformCaching) {
                    // Live streams (Twitch HLS, YouTube live) — skip URL redirect/probe entirely.
                    // FFmpeg handles HLS redirects natively; the extra HTTP roundtrips here
                    // were adding 2-5s per live stream startup with no benefit.
                    dbg("playOnce: live/platform stream, skipping HTTP probe and resolve");

                    // For direct .m3u8 URLs (not from Twitch/YouTube which already
                    // resolved to a specific variant), parse the master playlist and
                    // pick the best variant within the user's quality budget. This
                    // avoids FFmpeg's unpredictable default ABR selection.
                    if (CollinsClientConfig.get().adaptiveBitrate
                            && url.toLowerCase(Locale.ROOT).endsWith(".m3u8")
                            && !url.contains("proxy.m3u8")) {
                        try {
                            java.util.List<HlsVariantPicker.VariantInfo> variants = HlsVariantPicker.listVariants(url, "Mozilla/5.0 (Collins/HLS)");
                            if (variants.size() >= 2) {
                                // Find the best variant within preferredYoutubeHeight
                                int target = preferredYoutubeHeight > 0 ? preferredYoutubeHeight : 1080;
                                int bestIdx = -1;
                                int bestH = -1;
                                for (int i = 0; i < variants.size(); i++) {
                                    int vh = variants.get(i).height();
                                    if (vh > 0 && vh <= target && vh > bestH) {
                                        bestH = vh;
                                        bestIdx = i;
                                    }
                                }
                                if (bestIdx < 0) bestIdx = 0; // fallback: lowest
                                String variantUrl = variants.get(bestIdx).url();
                                dbg("playOnce: HLS variant selected " + variants.get(bestIdx).height()
                                        + "p from " + variants.size() + " variants (target=" + target + "p)");
                                url = variantUrl;
                                hlsMasterUrl = url; // store for potential ABR switching
                                // Initialize ABR controller with all variants
                                abrController = new AbrController();
                                abrController.setVariants(variants, bestIdx);
                            }
                        } catch (Exception e) {
                            dbg("playOnce: HLS variant selection failed: " + e.getMessage());
                        }
                    }
                } else {
                    String resolved = UrlResolver.tryResolveUrl(url);
                    if (resolved != null) {
                        dbg("playOnce: resolved url=" + resolved);
                        url = resolved;
                    }

                    UrlResolver.ProbeResult pr = UrlResolver.probeUrl(url);
                    if (pr == null) {
                        dbg("playOnce: probeUrl failed for " + url);
                        sink.onDownloadStart("collins.video.downloading");
                        VideoCache.CacheResult cr = VideoCache.ensureCachedToDiskFallback(originalUrl, url, sink, mySessionId, this);
                        if (sessionId != mySessionId || !running) {
                            dbg("playOnce: session changed during fallback, aborting");
                            return false;
                        }
                        if (cr != null && cr.path() != null) {
                            sink.onDownloadComplete();
                            url = toFFmpegPath(cr.path().toString());
                            dbg("playOnce: fallback cached path=" + url + " ct=" + cr.contentType());
                            try {
                                if (cr.contentType() != null && cr.contentType().toLowerCase(Locale.ROOT).contains("video/mp4")) {
                                    forceMp4Demuxer = true;
                                }
                            } catch (Exception ignored) {
                            }
                        } else {
                            return false;
                        }
                    } else {
                        if (pr.finalUrl != null && !pr.finalUrl.isBlank()) url = pr.finalUrl;
                        dbg("playOnce: probe ok finalUrl=" + pr.finalUrl + " code=" + pr.httpCode + " ct=" + pr.contentType + " range=" + pr.supportsRange + " cd=" + pr.contentDisposition);

                        if (pr.httpCode >= 400) {
                            dbg("playOnce: abort due to http error code=" + pr.httpCode + " url=" + url);
                            try {
                                String hash = VideoCache.sha256Hex(originalUrl.trim());
                                VideoCache.DISK_CACHE_LAST_FAIL_MS.remove(hash);
                            } catch (Exception ignored) {
                            }
                            sink.onDownloadStart("collins.video.downloading");
                            VideoCache.CacheResult cr = VideoCache.ensureCachedToDiskFallback(originalUrl, url, sink, mySessionId, this);
                            if (sessionId != mySessionId || !running) {
                                dbg("playOnce: session changed during http error fallback, aborting");
                                return false;
                            }
                            if (cr != null && cr.path() != null) {
                                sink.onDownloadComplete();
                                url = toFFmpegPath(cr.path().toString());
                                dbg("playOnce: fallback cached path=" + url + " ct=" + cr.contentType());
                            } else {
                                return false;
                            }
                        }

                        String ctLower = null;
                        if (pr.contentType != null) {
                            ctLower = pr.contentType.toLowerCase(Locale.ROOT);
                            if (ctLower.contains("video/mp4")) {
                                forceMp4Demuxer = true;
                            }
                        }

                        boolean preferStreaming = CollinsClientConfig.get().preferStreaming;
                        StreamPolicy.Decision streamDecision = StreamPolicy.evaluate(pr, url, preferStreaming);

                        dbg("playOnce: streamDecision=" + streamDecision.reason()
                                + " mode=" + streamDecision.mode()
                                + " forceMp4Demuxer=" + forceMp4Demuxer
                                + " url=" + url);

                        if (streamDecision.mode() == StreamPolicy.Mode.STREAM) {
                            // Direct HTTP streaming: skip disk cache, let FFmpeg
                            // open the URL over the network. The meta probe and
                            // decode loop will both read from the HTTP source.
                            // If the meta probe fails, we fall back to disk cache
                            // (see the catch block below).
                            dbg("playOnce: streaming directly over HTTP, skipping disk cache");
                            streamingAttempted = true;
                            streamingOriginalUrl = originalUrl;
                            streamingProbeResult = pr;
                            streamingCtLower = ctLower;
                        } else if (streamDecision.mode() == StreamPolicy.Mode.PROGRESSIVE) {
                            // Progressive download: server doesn't support Range,
                            // so we can't let FFmpeg seek. Instead, open an HTTP
                            // connection ourselves, tee the bytes to a cache file
                            // while piping them to FFmpeg via InputStream.
                            // Playback starts immediately; the file becomes a
                            // complete cache entry once the download finishes.
                            dbg("playOnce: progressive download (tee to disk + pipe to FFmpeg)");
                            streamingAttempted = true;
                            streamingOriginalUrl = originalUrl;
                            streamingProbeResult = pr;
                            streamingCtLower = ctLower;

                            try {
                                String hash = VideoCache.sha256Hex(originalUrl.trim());
                                Path cacheDir = VideoCache.getCacheDir();
                                Path progressiveFile = cacheDir.resolve(hash + ".bin");
                                java.net.HttpURLConnection httpConn = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                                httpConn.setRequestProperty("User-Agent", "Collins/1.0");
                                httpConn.setConnectTimeout(15000);
                                httpConn.setReadTimeout(30000);
                                httpConn.connect();
                                int respCode = httpConn.getResponseCode();
                                if (respCode < 200 || respCode >= 300) {
                                    httpConn.disconnect();
                                    throw new Exception("HTTP " + respCode + " for progressive download");
                                }
                                InputStream httpIn = httpConn.getInputStream();
                                OutputStream fileOut = Files.newOutputStream(progressiveFile);
                                progressiveStream = new ProgressiveDownloadStream(httpIn, fileOut, progressiveFile);
                                dbg("playOnce: progressive stream opened, tee file=" + progressiveFile);
                            } catch (Exception progErr) {
                                dbg("playOnce: progressive download setup failed: " + progErr.getMessage() + ", falling back to cache");
                                if (progressiveStream != null) {
                                    try { progressiveStream.abandonDownload(); } catch (Exception ignored) {}
                                    progressiveStream = null;
                                }
                                streamingAttempted = false;
                                // Fall through to cache path below
                                sink.onDownloadStart("collins.video.downloading");
                                Path cachedFile = VideoCache.ensureCachedToDisk(originalUrl, url, pr, sink, mySessionId, this);
                                if (sessionId != mySessionId || !running) {
                                    dbg("playOnce: session changed during progressive fallback download, aborting");
                                    return false;
                                }
                                if (cachedFile != null) {
                                    sink.onDownloadComplete();
                                    url = toFFmpegPath(cachedFile.toString());
                                    dbg("playOnce: progressive fallback cached path=" + url);
                                    try {
                                        long fileSize = Files.size(cachedFile);
                                        sink.onCachedFileUsed(cachedFile.toString(), fileSize);
                                    } catch (Exception ignored) {}
                                } else {
                                    return false;
                                }
                            }
                        } else {
                            sink.onDownloadStart("collins.video.downloading");

                            Path cachedFile = VideoCache.ensureCachedToDisk(originalUrl, url, pr, sink, mySessionId, this);
                            if (sessionId != mySessionId || !running) {
                                dbg("playOnce: session changed during download, aborting");
                                return false;
                            }

                            if (cachedFile != null) {
                                sink.onDownloadComplete();
                                url = toFFmpegPath(cachedFile.toString());
                                dbg("playOnce: cached path=" + url);
                                try {
                                    long fileSize = Files.size(cachedFile);
                                    sink.onCachedFileUsed(cachedFile.toString(), fileSize);
                                } catch (Exception ignored) {}
                                if (ctLower != null && ctLower.contains("video/mp4")) {
                                    forceMp4Demuxer = true;
                                }
                            } else {
                                dbg("playOnce: ensureCachedToDisk returned null, trying fallback");
                                try {
                                    String hash = VideoCache.sha256Hex(originalUrl.trim());
                                    VideoCache.DISK_CACHE_LAST_FAIL_MS.remove(hash);
                                } catch (Exception ignored) {
                                }
                                VideoCache.CacheResult cr = VideoCache.ensureCachedToDiskFallback(originalUrl, url, sink, mySessionId, this);
                                if (sessionId != mySessionId || !running) {
                                    dbg("playOnce: session changed during fallback download, aborting");
                                    return false;
                                }

                                if (cr != null && cr.path() != null) {
                                    sink.onDownloadComplete();
                                    url = toFFmpegPath(cr.path().toString());
                                    dbg("playOnce: fallback cached path=" + url + " ct=" + cr.contentType());
                                    try {
                                        long fileSize = Files.size(cr.path());
                                        sink.onCachedFileUsed(cr.path().toString(), fileSize);
                                    } catch (Exception ignored) {}
                                    try {
                                        if (cr.contentType() != null && cr.contentType().toLowerCase(Locale.ROOT).contains("video/mp4")) {
                                            forceMp4Demuxer = true;
                                        }
                                    } catch (Exception ignored) {
                                    }
                                } else {
                                    return false;
                                }
                            }
                        }
                    }
                }
            } else {
                dbg("playOnce: local file detected, skipping HTTP probe url=" + url);
                forceMp4Demuxer = url.toLowerCase(Locale.ROOT).endsWith(".mp4");
            }
            // Диагностика локального файла перед FFmpeg
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                try {
                    Path p = Path.of(url);
                    boolean exists = Files.exists(p);
                    long size = exists ? Files.size(p) : -1;
                    boolean readable = Files.isReadable(p);
                    dbg("playOnce: local file check path=" + url + " exists=" + exists + " size=" + size + " readable=" + readable);

                    if (exists && size > 0) {
                        // Читаем первые байты для проверки
                        try (var fis = Files.newInputStream(p)) {
                            byte[] header = new byte[8];
                            int read = fis.read(header);
                            String magic = new String(header, 4, 4, StandardCharsets.US_ASCII);
                            dbg("playOnce: file header read=" + read + " magic=" + magic);
                        }
                    }
                } catch (Exception diagErr) {
                    dbg("playOnce: file diagnostics failed: " + diagErr.getMessage());
                }
            }

            if (progressiveStream != null) {
                // Progressive mode: the stream can only be read once, so we
                // skip the separate meta probe. Metadata (dimensions, fps,
                // duration) will be extracted from the decode grabber after
                // start() in the decode section below.
                dbg("playOnce: skipping meta probe for progressive download");
            } else
            try (FFmpegFrameGrabber meta = new FFmpegFrameGrabber(url)) {
                if (forceMp4Demuxer) {
                    try {
                        meta.setFormat("mp4");
                    } catch (Exception ignored) {
                    }
                }
                FFmpegOptions.applyNetOptions(meta, url, resolvedPlatformLive);
                FFmpegOptions.applyHwAccel(meta);
                // Expose the probe grabber to stop() too. Without this, a
                // user-initiated stop while FFmpeg is blocked inside the HLS
                // demuxer's open phase (e.g. retrying a 403'd manifest) is
                // ignored - running=false alone does not unblock native I/O.
                this.activeGrabber = meta;
                meta.start();
                videoW = meta.getImageWidth();
                videoH = meta.getImageHeight();
                fps = meta.getVideoFrameRate();
                long lenUs = meta.getLengthInTime();
                durationMs = lenUs > 0 ? (lenUs / 1000L) : 0L;
                meta.stop();
                this.activeGrabber = null;
            } catch (Exception e) {
                this.activeGrabber = null;
                dbg("playOnce: FFmpeg meta failed url=" + url + " err=" + e);

                // Streaming fallback: if we attempted direct HTTP streaming
                // and FFmpeg couldn't open the URL (network timeout, 403,
                // TLS handshake failure, etc.), retry once through the
                // disk-cache path. This gives us the resilience of caching
                // while still avoiding the download wait for the common case.
                boolean urlIsHttp = url.startsWith("http://") || url.startsWith("https://");
                if (streamingAttempted && urlIsHttp) {
                    dbg("playOnce: streaming failed, falling back to disk cache");
                    streamingAttempted = false; // prevent re-entry

                    sink.onDownloadStart("collins.video.downloading");
                    Path cachedFile = VideoCache.ensureCachedToDisk(
                            streamingOriginalUrl, url, streamingProbeResult, sink, mySessionId, this);
                    if (sessionId != mySessionId || !running) {
                        dbg("playOnce: session changed during streaming fallback, aborting");
                        return false;
                    }
                    if (cachedFile != null) {
                        sink.onDownloadComplete();
                        url = toFFmpegPath(cachedFile.toString());
                        dbg("playOnce: streaming fallback cached path=" + url);
                        try {
                            long fileSize = Files.size(cachedFile);
                            sink.onCachedFileUsed(cachedFile.toString(), fileSize);
                        } catch (Exception ignored) {}
                        if (streamingCtLower != null && streamingCtLower.contains("video/mp4")) {
                            forceMp4Demuxer = true;
                        }

                        // Retry meta probe with the local cached file
                        try (FFmpegFrameGrabber meta2 = new FFmpegFrameGrabber(url)) {
                            if (forceMp4Demuxer) {
                                try { meta2.setFormat("mp4"); } catch (Exception ignored) {}
                            }
                            FFmpegOptions.applyNetOptions(meta2, url, resolvedPlatformLive);
                            FFmpegOptions.applyHwAccel(meta2);
                            this.activeGrabber = meta2;
                            meta2.start();
                            videoW = meta2.getImageWidth();
                            videoH = meta2.getImageHeight();
                            fps = meta2.getVideoFrameRate();
                            long lenUs = meta2.getLengthInTime();
                            durationMs = lenUs > 0 ? (lenUs / 1000L) : 0L;
                            meta2.stop();
                            this.activeGrabber = null;
                        } catch (Exception e2) {
                            this.activeGrabber = null;
                            dbg("playOnce: fallback meta also failed url=" + url + " err=" + e2);
                            try {
                                Path badFile = Path.of(url);
                                if (Files.exists(badFile)) {
                                    Files.deleteIfExists(badFile);
                                    String hash = VideoCache.sha256Hex(originalUrl.trim());
                                    VideoCache.DISK_CACHE_LAST_FAIL_MS.remove(hash);
                                }
                            } catch (Exception ignored) {}
                            return false;
                        }
                    } else {
                        dbg("playOnce: streaming fallback cache also failed");
                        return false;
                    }
                } else if (!urlIsHttp) {
                    try {
                        Path badFile = Path.of(url);
                        if (Files.exists(badFile)) {
                            dbg("playOnce: deleting corrupted cache file: " + url);
                            Files.deleteIfExists(badFile);
                            // Удаляем из VideoCache.DISK_CACHE_LAST_FAIL_MS чтобы можно было перезагрузить
                            String hash = VideoCache.sha256Hex(originalUrl.trim());
                            VideoCache.DISK_CACHE_LAST_FAIL_MS.remove(hash);
                        }
                    } catch (Exception deleteErr) {
                        dbg("playOnce: failed to delete corrupted cache: " + deleteErr.getMessage());
                    }
                } else {
                    // HTTP URL but streaming was not attempted (cache path failed)
                    return false;
                }
            }

            long max = 12L * 60L * 60L * 1000L;
            if (durationMs < 0 || durationMs > max) durationMs = 0L;

            if (fps <= 0) fps = 30.0;
            if (!skipPlatformCaching) {
                META_CACHE.put(metaCacheKey, new CachedMeta(url, forceMp4Demuxer, videoW, videoH, fps, durationMs, System.currentTimeMillis()));
            }
            if (durationMs > 0) {
                sink.onDuration(durationMs);
            }
        }

        boolean isProgressive = progressiveStream != null;

        if (!isProgressive && (videoW <= 0 || videoH <= 0)) {
            return false;
        }

        // 2) target размер — for progressive, we don't know dimensions yet.
        // Use the probe's content-type hint or default to 1920x1080; the
        // actual size will be read from the grabber after start().
        VideoSizeUtil.Size target;
        if (isProgressive) {
            // Placeholder — will be recalculated after grabber.start()
            target = VideoSizeUtil.pick(blocksW, blocksH, 1920, 1080);
        } else {
            target = VideoSizeUtil.pick(blocksW, blocksH, videoW, videoH);
        }

        // 3) декод
        // For progressive download, feed the tee stream to FFmpeg.
        // For all other modes, use the URL or file path.
        FFmpegFrameGrabber grabber;
        if (isProgressive) {
            grabber = new FFmpegFrameGrabber((InputStream) progressiveStream);
        } else {
            grabber = new FFmpegFrameGrabber(url);
        }
        try (FFmpegFrameGrabber g = grabber) {
            if (forceMp4Demuxer) {
                try {
                    g.setFormat("mp4");
                } catch (Exception ignored) {
                }
            }
            if (!isProgressive) {
                FFmpegOptions.applyNetOptions(g, url, resolvedPlatformLive);

                // Pre-input seek: set 'ss' before start() so FFmpeg can use
                // HTTP Range (or lseek for local files) to position the input
                // near the target before the demuxer opens. This avoids
                // downloading and discarding the file prefix.
                long preSeekMs = resolvedPlatformLive ? 0L : seekMs;
                if (preSeekMs > 0) {
                    SeekOptimizer.applyPreSeek(g, preSeekMs);
                }
            }
            g.setImageWidth(target.w());
            g.setImageHeight(target.h());

            // GPU YUV path: decode as I420 (YUV 4:2:0) and let the shader do
            // YUV→RGB on the GPU. CPU just copies three byte planes — no
            // per-pixel color conversion at all.
            //
            // CPU RGBA path: swscale outputs R,G,B,A which read as
            // 0xAABBGGRR (little-endian int) == NativeImage ABGR format,
            // so no per-pixel conversion is needed either.
            boolean useGpuYuv = CollinsClientConfig.get().gpuYuvConversion;
            int pixelFormat = useGpuYuv ? avutil.AV_PIX_FMT_YUV420P : avutil.AV_PIX_FMT_RGBA;
            g.setPixelFormat(pixelFormat);

            HwAccelBackend backend = CollinsClientConfig.get().resolvedHwAccelBackend();
            try {
                FFmpegOptions.applyHwAccel(g, backend);
                g.start();
            } catch (Exception hwFail) {
                if (backend.isHardware()) {
                    dbg("playOnce: hwaccel " + backend + " failed (" + hwFail.getMessage()
                        + "), retrying with software decoder");
                    try { g.stop(); } catch (Exception ignored) {}
                    FFmpegOptions.applyHwAccel(g, HwAccelBackend.NONE);
                    g.start();
                } else {
                    throw hwFail;
                }
            }
            this.activeGrabber = g;

            // Progressive mode: extract metadata now, since we skipped the
            // separate meta probe. Also recalculate target size if the actual
            // dimensions differ from our 1920x1080 placeholder.
            if (isProgressive) {
                videoW = g.getImageWidth();
                videoH = g.getImageHeight();
                fps = g.getVideoFrameRate();
                long lenUs = g.getLengthInTime();
                durationMs = lenUs > 0 ? (lenUs / 1000L) : 0L;
                if (durationMs < 0 || durationMs > 12L * 60L * 60L * 1000L) durationMs = 0L;
                if (fps <= 0) fps = 30.0;
                dbg("playOnce: progressive meta extracted w=" + videoW + " h=" + videoH
                    + " fps=" + fps + " dur=" + durationMs);
                if (videoW <= 0 || videoH <= 0) {
                    dbg("playOnce: progressive meta invalid, aborting");
                    return false;
                }
                target = VideoSizeUtil.pick(blocksW, blocksH, videoW, videoH);
            }

            dbg("playOnce: FFmpeg started url=" + url + " target=" + target.w() + "x" + target.h()
                + " forceMp4=" + forceMp4Demuxer + " hwaccel=" + backend + " progressive=" + isProgressive);

            long openLagMs = (requestEpochMs > 0) ? Math.max(0L, System.currentTimeMillis() - requestEpochMs) : 0L;
            long effectiveSeekMs = resolvedPlatformLive ? 0L : (seekMs + openLagMs);

            // Skip seeking for progressive downloads — pipe streams are not
            // seekable. The seek will take effect once the download completes
            // and a subsequent playback uses the cached file.
            if (!isProgressive && effectiveSeekMs > 0) {
                long seekTargetUs = effectiveSeekMs * 1000L;
                boolean isHttp = url != null && (url.startsWith("http://") || url.startsWith("https://"));

                SeekOptimizer.SeekResult sr = SeekOptimizer.performSeek(
                        g, seekTargetUs, isHttp,
                        () -> running && sessionId == mySessionId);

                if (sr.landed() && sr.skipped() > 0) {
                    dbg("playOnce: seek landed at " + sr.actualUs() / 1000L + "ms"
                        + " gap=" + sr.gapMs() + "ms skipped=" + sr.skipped() + " frames");
                } else if (sr.landed() && sr.gapMs() > 0) {
                    dbg("playOnce: seek to keyframe, gap=" + sr.gapMs()
                        + "ms (skipping frame-by-frame, starting from keyframe)");
                }
            }

            int sampleRate = g.getSampleRate() > 0 ? g.getSampleRate() : 48000;
            int channels = g.getAudioChannels() > 0 ? g.getAudioChannels() : 2;
            channels = Math.min(2, channels);
            if (fps <= 0) {
                fps = g.getVideoFrameRate();
                if (fps <= 0) fps = 30.0;
            }

            // инициализируем видео
            sink.initVideo(videoW, videoH, target.w(), target.h(), fps);
            sink.onDuration(durationMs);

            // кэш для BGR24 данных (не буфер кадров - те теперь в VideoScreen)
            final int pixels = target.w() * target.h();

            boolean hasAnyAudio = false;
            long wallStartNs = 0;
            boolean wallStarted = false;

            try (VideoAudioPlayer audio = new VideoAudioPlayer(sampleRate, channels)) {
                currentAudio = audio;
                audio.setGain(gain);

                long baseStreamTsUs = Long.MIN_VALUE;
                long videoFrameIndex = 0;

                long lastDecodeLogNs = 0;
                long DECODE_LOG_INTERVAL_NS = 2_000_000_000L;
                long maxGrabUs = 0;
                long maxConvertUs = 0;

                boolean ended = false;

                while (running && sessionId == mySessionId) {
                    long grabStart = System.nanoTime();
                    Frame frame = g.grab();
                    long grabEnd = System.nanoTime();
                    if (frame == null) {
                        ended = true;
                        break;
                    }

                    long tsUsForPace = frame.timestamp;
                    if (tsUsForPace <= 0) tsUsForPace = g.getTimestamp();

                    if (tsUsForPace > 0 && baseStreamTsUs == Long.MIN_VALUE) {
                        baseStreamTsUs = tsUsForPace;
                    }

                    if (frame.samples != null) {
                        hasAnyAudio = true;

                        if (!sink.isBufferReady()) {
                            audio.prebufferSamples(frame.samples, channels);
                            continue;
                        }

                        if (!wallStarted) {
                            wallStarted = true;
                            wallStartNs = System.nanoTime();
                            sink.onPlaybackClockStart(wallStartNs);
                        }

                        if (!audio.isStarted()) audio.startPlayback();
                        if (audio.hasPrebuffer()) audio.flushPrebuffer();
                        audio.writeSamples(frame.samples, channels);
                        continue;
                    }

                    if (frame.image == null || frame.image.length == 0) continue;

                    videoFrameIndex++;

                    if (!hasAnyAudio) {
                        // без аудио: декодер бежит пока буфер не полон
                        // пейсинг делается на render thread
                        while (running && sessionId == mySessionId && !sink.canAcceptFrame()) {
                            // буфер полон - ждём пока render thread освободит место
                            LockSupport.parkNanos(1_000_000L); // 1ms
                            if (Thread.interrupted()) return false;
                        }
                    }

                    long convertStart = System.nanoTime(); // ПОСЛЕ пейсинга

                    long relativeTs = (baseStreamTsUs != Long.MIN_VALUE && tsUsForPace > 0) ? (tsUsForPace - baseStreamTsUs) : 0;

                    int w = target.w();
                    int h = target.h();

                    // Defensive: skip frames whose dims do not match our scaler target.
                    // Happens during HLS ABR transitions when the swscale context is rebuilding;
                    // decoding such a frame produces green/garbage stripes.
                    if (frame.imageWidth != w || frame.imageHeight != h) {
                        continue;
                    }

                    ByteBuffer bb = (ByteBuffer) frame.image[0];
                    if (bb == null) continue;

                    if (useGpuYuv) {
                        // --- I420 path: three separate byte planes ---
                        // I420 layout in the buffer: Y plane (w×h), then U (w/2×h/2), then V (w/2×h/2)
                        int ySize = w * h;
                        int uvW = (w + 1) / 2;
                        int uvH = (h + 1) / 2;
                        int uvSize = uvW * uvH;
                        int strideBytes = frame.imageStride;

                        byte[][] yuvBufs = sink.borrowYuvBuffers();
                        if (yuvBufs == null) {
                            LockSupport.parkNanos(1_000_000L);
                            continue;
                        }
                        byte[] yOut = yuvBufs[0];
                        byte[] uOut = yuvBufs[1];
                        byte[] vOut = yuvBufs[2];

                        // Ensure borrowed buffers are large enough
                        if (yOut.length < ySize || uOut.length < uvSize || vOut.length < uvSize) {
                            yOut = new byte[ySize];
                            uOut = new byte[uvSize];
                            vOut = new byte[uvSize];
                        }

                        // Copy Y plane (may have stride padding)
                        if (strideBytes <= 0 || strideBytes == w) {
                            bb.position(0);
                            bb.get(yOut, 0, ySize);
                        } else {
                            for (int row = 0; row < h; row++) {
                                bb.position(row * strideBytes);
                                bb.get(yOut, row * w, w);
                            }
                        }

                        // Copy U plane (half res)
                        int uvStride = strideBytes / 2;
                        if (uvStride <= 0 || uvStride == uvW) {
                            bb.position(ySize);
                            bb.get(uOut, 0, uvSize);
                        } else {
                            for (int row = 0; row < uvH; row++) {
                                bb.position(ySize + row * uvStride);
                                bb.get(uOut, row * uvW, uvW);
                            }
                        }

                        // Copy V plane (half res)
                        int vOffset = ySize + uvSize;
                        if (uvStride <= 0 || uvStride == uvW) {
                            bb.position(vOffset);
                            bb.get(vOut, 0, uvSize);
                        } else {
                            for (int row = 0; row < uvH; row++) {
                                bb.position(vOffset + row * uvStride);
                                bb.get(vOut, row * uvW, uvW);
                            }
                        }

                        long convertEnd = System.nanoTime();
                        long grabUs = (grabEnd - grabStart) / 1000L;
                        long convertUs = (convertEnd - convertStart) / 1000L;
                        if (grabUs > maxGrabUs) maxGrabUs = grabUs;

                        // Feed grab latency to ABR controller for adaptive switching
                        if (abrController != null && abrController.isEnabled()) {
                            AbrController.Action abrAction = abrController.recordGrab(grabUs);
                            if (abrAction != AbrController.Action.NONE) {
                                String newVariantUrl = abrController.variantUrlFor(abrAction);
                                if (newVariantUrl != null) {
                                    dbg("ABR: switching " + abrAction + " to variant idx="
                                        + (abrAction == AbrController.Action.DOWNSCALE
                                            ? abrController.currentIndex() - 1
                                            : abrController.currentIndex() + 1)
                                        + " (grab=" + grabUs + "us)");
                                    currentVariantUrl = newVariantUrl;
                                    abrSwitchRequested = true;
                                }
                            }
                        }
                        if (convertUs > maxConvertUs) maxConvertUs = convertUs;
                        if (convertEnd - lastDecodeLogNs >= DECODE_LOG_INTERVAL_NS) {
                            lastDecodeLogNs = convertEnd;
                            maxGrabUs = 0;
                            maxConvertUs = 0;
                        }

                        sink.onFrameYuv(yOut, uOut, vOut, w, h, relativeTs);
                        continue;
                    }

                    // --- RGBA path (original) ---

                    int[] out = sink.borrowBuffer();
                    if (out == null) {
                        LockSupport.parkNanos(1_000_000L);
                        continue;
                    }

                    // RGBA: 4 байта на пиксель, читаем little-endian как int.
                    // Байты R,G,B,A -> int 0xAABBGGRR == формат текстуры (ABGR),
                    // поэтому никакой попиксельной конверсии не нужно — только
                    // массовое копирование int-ов.
                    int strideBytes = frame.imageStride;
                    int rowInts = w;
                    int rowBytes = w * 4;
                    int avail = bb.limit();

                    ByteBuffer src = bb.duplicate().order(ByteOrder.LITTLE_ENDIAN);

                    if (strideBytes <= 0 || strideBytes == rowBytes) {
                        if (avail < rowBytes * h) {
                            sink.returnBuffer(out);
                            continue;
                        }
                        src.position(0);
                        IntBuffer ib = src.asIntBuffer();
                        ib.get(out, 0, pixels);
                    } else {
                        if (avail < strideBytes * h) {
                            sink.returnBuffer(out);
                            continue;
                        }
                        for (int y = 0; y < h; y++) {
                            src.position(y * strideBytes);
                            IntBuffer ib = src.asIntBuffer();
                            ib.get(out, y * rowInts, rowInts);
                        }
                    }

                    long convertEnd = System.nanoTime();

                    long grabUs = (grabEnd - grabStart) / 1000L;
                    long convertUs = (convertEnd - convertStart) / 1000L; // только конвертация, без пейсинга
                    if (grabUs > maxGrabUs) maxGrabUs = grabUs;
                    if (convertUs > maxConvertUs) maxConvertUs = convertUs;

                    if (convertEnd - lastDecodeLogNs >= DECODE_LOG_INTERVAL_NS) {
                        lastDecodeLogNs = convertEnd;
                        maxGrabUs = 0;
                        maxConvertUs = 0;
                    }

                    sink.onFrame(out, target.w(), target.h(), relativeTs);
                }

                if (abrSwitchRequested) {
                    // ABR wants to switch variants: break out of the decode loop.
                    // The outer runLoop will restart playOnce with currentVariantUrl.
                    dbg("playOnce: ABR switch requested, breaking decode loop");
                } else if (ended) {
                    sink.onEnded(durationMs);
                }

            } catch (LineUnavailableException e) {
            } finally {
                currentAudio = null;
                this.activeGrabber = null;
                try {
                    g.stop();
                } catch (Exception ignored) {
                }
                // g.close() is implicitly called by the
                // try-with-resources around the FFmpegFrameGrabber
                // declaration above; do NOT call it manually here, that
                // would close the native context twice.

                // Close progressive stream if active — this flushes the
                // tee file and closes the HTTP connection.
                if (progressiveStream != null) {
                    try { progressiveStream.close(); } catch (Exception ignored) {}
                    progressiveStream = null;
                }
            }

        } catch (Exception e) {
            dbg("playOnce: FFmpeg decode failed url=" + url + " err=" + e);
            this.activeGrabber = null;

            // Progressive fallback: if the progressive stream failed to decode
            // (corrupt data, moov atom at end of MP4, etc.), abandon it and
            // retry through the disk-cache path. The partial tee file may
            // already be on disk, but it's likely incomplete.
            if (isProgressive && streamingAttempted) {
                dbg("playOnce: progressive decode failed, falling back to disk cache");
                if (progressiveStream != null) {
                    try { progressiveStream.abandonDownload(); } catch (Exception ignored) {}
                    progressiveStream = null;
                }
                streamingAttempted = false;

                // Delete the partial tee file
                try {
                    String hash = VideoCache.sha256Hex(originalUrl.trim());
                    Path cacheDir = VideoCache.getCacheDir();
                    Path partialFile = cacheDir.resolve(hash + ".bin");
                    Files.deleteIfExists(partialFile);
                    VideoCache.DISK_CACHE_LAST_FAIL_MS.remove(hash);
                } catch (Exception ignored) {}

                sink.onDownloadStart("collins.video.downloading");
                Path cachedFile = VideoCache.ensureCachedToDisk(
                        streamingOriginalUrl, url, streamingProbeResult, sink, mySessionId, this);
                if (sessionId != mySessionId || !running) {
                    return false;
                }
                if (cachedFile != null) {
                    sink.onDownloadComplete();
                    String cachedUrl = toFFmpegPath(cachedFile.toString());
                    dbg("playOnce: progressive fallback cached path=" + cachedUrl);
                    try {
                        long fileSize = Files.size(cachedFile);
                        sink.onCachedFileUsed(cachedFile.toString(), fileSize);
                    } catch (Exception ignored) {}
                    // Don't retry playback here — let the caller re-invoke
                    // playOnce with the cached file. Returning false signals
                    // failure, and the caller will retry.
                }
            }
            return false;
        }

        // If ABR requested a switch, don't signal ended — just return true
        // so runLoop restarts playOnce with the new variant URL.
        if (abrSwitchRequested) {
            abrSwitchRequested = false;
            abrController.onSwitched(abrController.lastAction());
            dbg("playOnce: returning for ABR restart with new variant");
        }
        return true;
    }



}
