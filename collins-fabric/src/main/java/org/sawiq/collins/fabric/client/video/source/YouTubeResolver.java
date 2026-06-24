package org.sawiq.collins.fabric.client.video.source;

import org.sawiq.collins.fabric.client.video.screen.VideoPlayer;

import net.fabricmc.loader.api.FabricLoader;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves platform URLs (YouTube, Twitch, RuTube, VK) to playable local
 * files or direct stream URLs using yt-dlp + ffmpeg.
 *
 * <p>Platform detection is delegated to {@link PlatformDetector};
 * binary lifecycle and subprocess execution to {@link YtdlpToolManager}.
 * This class owns the resolution orchestration, VOD download pipeline,
 * and on-disk cache management.</p>
 */
public final class YouTubeResolver {

    private YouTubeResolver() {
    }

    private static final String META_PREFIX = "CollinsMeta:";
    private static final boolean DEBUG = true;

    // ==================== Records ====================

    public record YouTubeResult(
        String directUrl,
        String videoId,
        long durationMs,
        String error,
        boolean needsDownload,
        boolean live
    ) {
        public boolean isSuccess() {
            return directUrl != null && !directUrl.isBlank();
        }
    }

    private record ResolvedUrl(String directUrl, String videoId, long resolvedAtMs, long durationMs) {
        boolean isExpired() {
            return System.currentTimeMillis() - resolvedAtMs > URL_CACHE_TTL_MS;
        }
    }

    private record StreamMeta(String sourceId, long durationMs, boolean live) {
    }

    // ==================== URL cache ====================

    private static final int URL_CACHE_MAX = 64;
    @SuppressWarnings("serial")
    private static final Map<String, ResolvedUrl> URL_CACHE =
        java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<String, ResolvedUrl>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, ResolvedUrl> eldest) {
                    return size() > URL_CACHE_MAX;
                }
            });
    private static final long URL_CACHE_TTL_MS = 5L * 60L * 60L * 1000L;

    // ==================== Progress patterns ====================

    private static final Pattern DOWNLOAD_PROGRESS_PATTERN = Pattern.compile(".*?(\\d{1,3}(?:\\.\\d+)?)%.*?of\\s+~?\\s*(\\d+(?:\\.\\d+)?)(?:\\s*)(B|KiB|MiB|GiB|TiB).*");
    private static final Pattern DOWNLOAD_PERCENT_PATTERN = Pattern.compile(".*?(\\d{1,3}(?:\\.\\d+)?)%.*");
    private static final Pattern DOWNLOAD_SIZE_PATTERN = Pattern.compile(".*?(\\d+(?:\\.\\d+)?)(?:\\s*)(B|KiB|MiB|GiB|TiB).*");
    private static final Pattern DURATION_JSON_PATTERN = Pattern.compile("\"duration\"\\s*:\\s*([0-9.]+)");
    private static final Pattern IS_LIVE_PATTERN = Pattern.compile("\"is_live\"\\s*:\\s*(true|false)", Pattern.CASE_INSENSITIVE);
    private static final Pattern LIVE_STATUS_PATTERN = Pattern.compile("\"live_status\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern ID_PATTERN = Pattern.compile("\"id\"\\s*:\\s*\"([^\"]+)\"");

    private static void dbg(String msg) {
        YtdlpToolManager.dbg(msg);
    }

    // ==================== Public API: delegates ====================

    // --- Platform detection (delegated to PlatformDetector) ---

    public static boolean isYouTubeUrl(String url) {
        return PlatformDetector.isYouTubeUrl(url);
    }

    public static boolean isTwitchUrl(String url) {
        return PlatformDetector.isTwitchUrl(url);
    }

    public static boolean isRuTubeUrl(String url) {
        return PlatformDetector.isRuTubeUrl(url);
    }

    public static boolean isVKUrl(String url) {
        return PlatformDetector.isVKUrl(url);
    }

    public static boolean isSupportedPlatformUrl(String url) {
        return PlatformDetector.isSupportedPlatformUrl(url);
    }

    public static String extractVideoId(String url) {
        return PlatformDetector.extractVideoId(url);
    }

    // --- Tool management (delegated to YtdlpToolManager) ---

    public static void cancelActiveDownloads() {
        YtdlpToolManager.cancelActiveDownloads();
    }

    public static boolean isYtdlpAvailable() {
        return YtdlpToolManager.isYtdlpAvailable();
    }

    public static boolean isDownloading() {
        return YtdlpToolManager.isDownloading();
    }

    public static int getDownloadProgress() {
        return YtdlpToolManager.getDownloadProgress();
    }

    public static void downloadYtdlpAsync() {
        YtdlpToolManager.downloadYtdlpAsync();
    }

    public static void downloadFfmpegAsync() {
        YtdlpToolManager.downloadFfmpegAsync();
    }

    public static String getYtdlpVersion() {
        return YtdlpToolManager.getYtdlpVersion();
    }

    public static boolean updateYtdlp() {
        return YtdlpToolManager.updateYtdlp();
    }

    public static void clearCache() {
        URL_CACHE.clear();
    }

    // ==================== Cache queries ====================

    public static boolean hasCachedVideo(String url) {
        return getCachedVideoPath(url, YouTubeQuality.DEFAULT) != null;
    }

    public static Path getCachedVideoPath(String url) {
        return getCachedVideoPath(url, YouTubeQuality.DEFAULT);
    }

    public static boolean hasCachedVideo(String url, int preferredHeight) {
        return getCachedVideoPath(url, preferredHeight) != null;
    }

    public static Path getCachedVideoPath(String url, int preferredHeight) {
        PlatformDetector.Platform platform = PlatformDetector.classifyPlatform(url);
        if (platform == null || platform == PlatformDetector.Platform.TWITCH) {
            // Twitch is live-only - no on-disk cache makes sense.
            return null;
        }
        String sourceId = PlatformDetector.extractPlatformId(platform, url);
        if (sourceId == null || sourceId.isBlank()) return null;

        int targetHeight = normalizeTargetHeight(preferredHeight);
        String cacheKey = cacheKey(sourceId, targetHeight);

        ResolvedUrl cached = URL_CACHE.get(cacheKey);
        if (cached != null && !cached.isExpired()) {
            try {
                Path cachedPath = Path.of(cached.directUrl());
                if (Files.isRegularFile(cachedPath)) {
                    return cachedPath;
                }
            } catch (Exception ignored) {
            }
        }

        return findCachedFile(getPlatformCacheDir(platform), sourceId, targetHeight);
    }

    // ==================== Resolution ====================

    public static YouTubeResult resolve(String url) {
        return resolve(url, YouTubeQuality.DEFAULT);
    }

    public static YouTubeResult resolve(String url, int preferredHeight) {
        return resolve(url, preferredHeight, null);
    }

    public static YouTubeResult resolve(String url, int preferredHeight, VideoPlayer.FrameSink sink) {
        if (url == null || url.isBlank()) {
            return new YouTubeResult(null, null, 0, "Empty URL", false, false);
        }

        PlatformDetector.Platform platform = PlatformDetector.classifyPlatform(url);
        if (platform == null) {
            return new YouTubeResult(null, null, 0, "Not a supported platform URL", false, false);
        }

        boolean youtube = platform == PlatformDetector.Platform.YOUTUBE;
        boolean twitch = platform == PlatformDetector.Platform.TWITCH;

        int targetHeight = normalizeTargetHeight(preferredHeight);

        String sourceId = PlatformDetector.extractPlatformId(platform, url);
        if (sourceId == null || sourceId.isBlank()) {
            sourceId = Integer.toHexString(url.hashCode());
        }

        // === Twitch fast path: direct GraphQL + HLS, no yt-dlp required. ===
        if (twitch) {
            String channel = PlatformDetector.extractTwitchChannel(url);
            if (channel != null && !channel.isBlank()) {
                String hlsUrl = TwitchStreamClient.resolveHlsUrl(channel, targetHeight);
                if (hlsUrl != null) {
                    dbg("resolve: twitch direct HLS for " + channel);
                    return new YouTubeResult(TwitchHlsProxy.wrap(hlsUrl), channel, 0L, null, false, true);
                }
                dbg("resolve: twitch direct HLS unavailable, falling back to yt-dlp");
            }

            if (!YtdlpToolManager.ensureYtdlpAvailable()) {
                if (YtdlpToolManager.isDownloading()) {
                    return new YouTubeResult(null, sourceId, 0, "yt-dlp downloading: " + YtdlpToolManager.getDownloadProgress() + "%", true, false);
                }
                return new YouTubeResult(null, sourceId, 0, "twitch resolver unavailable", true, false);
            }
            try {
                String directUrl = resolveDirectStreamUrl(url, targetHeight, false);
                return new YouTubeResult(TwitchHlsProxy.wrap(directUrl), sourceId, 0L, null, false, true);
            } catch (Exception e) {
                dbg("resolve: twitch yt-dlp fallback error " + e.getMessage());
                return new YouTubeResult(null, sourceId, 0, "Resolution failed: " + e.getMessage(), false, false);
            }
        }

        // === VOD cache fast path (replays, no network) ===
        Path platformCacheDir = getPlatformCacheDir(platform);
        if (sourceId != null && !sourceId.isBlank() && !sourceId.equals(Integer.toHexString(url.hashCode()))) {
            String cacheKey = cacheKey(sourceId, targetHeight);
            ResolvedUrl cached = URL_CACHE.get(cacheKey);
            if (cached != null && !cached.isExpired()) {
                Path cachedPath = Path.of(cached.directUrl());
                if (Files.isRegularFile(cachedPath)) {
                    notifyCachedFileUsed(cachedPath, sink);
                    dbg("resolve: fast path memory-cached local file for " + platform + ":" + sourceId);
                    return new YouTubeResult(cached.directUrl, sourceId, cached.durationMs, null, false, false);
                }
            }
            Path cachedFile = findCachedFile(platformCacheDir, sourceId, targetHeight);
            if (cachedFile != null) {
                long durationMs = readCachedDuration(platformCacheDir, sourceId);
                URL_CACHE.put(cacheKey, new ResolvedUrl(cachedFile.toString(), sourceId, System.currentTimeMillis(), durationMs));
                notifyCachedFileUsed(cachedFile, sink);
                dbg("resolve: fast path disk-cached file for " + platform + ":" + sourceId + " quality=" + targetHeight);
                return new YouTubeResult(cachedFile.toString(), sourceId, durationMs, null, false, false);
            }
        }

        // === YouTube live fast path: direct hlsManifestUrl, no yt-dlp required. ===
        if (youtube) {
            String videoId = PlatformDetector.extractVideoId(url);
            if (videoId != null && !videoId.isBlank()) {
                String liveHls = YouTubeLiveClient.resolveLiveHlsUrl(videoId, targetHeight);
                if (liveHls != null) {
                    dbg("resolve: youtube direct live HLS for " + videoId);
                    return new YouTubeResult(liveHls, videoId, 0L, null, false, true);
                }
            }
        }

        // === yt-dlp VOD path: works for YouTube / RuTube / VK. ===
        if (!YtdlpToolManager.ensureYtdlpAvailable()) {
            if (YtdlpToolManager.isDownloading()) {
                return new YouTubeResult(null, sourceId, 0, "yt-dlp downloading: " + YtdlpToolManager.getDownloadProgress() + "%", true, false);
            }
            return new YouTubeResult(null, sourceId, 0, "yt-dlp not available", true, false);
        }

        try {
            StreamMeta meta = resolveStreamMeta(url, youtube);
            if ((meta.sourceId() != null) && !meta.sourceId().isBlank()) {
                sourceId = meta.sourceId();
            }

            if (meta.live()) {
                String directUrl = resolveDirectStreamUrl(url, targetHeight, youtube);
                return new YouTubeResult(directUrl, sourceId, 0L, null, false, true);
            }

            // VOD branch - re-check cache with authoritative source id
            String cacheKey = cacheKey(sourceId, targetHeight);
            ResolvedUrl cached = URL_CACHE.get(cacheKey);
            if (cached != null && !cached.isExpired()) {
                Path cachedPath = Path.of(cached.directUrl());
                if (Files.isRegularFile(cachedPath)) {
                    notifyCachedFileUsed(cachedPath, sink);
                    dbg("resolve: using memory-cached local file for " + platform + ":" + sourceId);
                    return new YouTubeResult(cached.directUrl, sourceId, cached.durationMs, null, false, false);
                }
            }

            Path cachedFile = findCachedFile(platformCacheDir, sourceId, targetHeight);
            if (cachedFile != null) {
                long durationMs = readCachedDuration(platformCacheDir, sourceId);
                URL_CACHE.put(cacheKey, new ResolvedUrl(cachedFile.toString(), sourceId, System.currentTimeMillis(), durationMs));
                notifyCachedFileUsed(cachedFile, sink);
                dbg("resolve: using disk-cached local file for " + platform + ":" + sourceId + " quality=" + targetHeight);
                return new YouTubeResult(cachedFile.toString(), sourceId, durationMs, null, false, false);
            }

            if (!YtdlpToolManager.ensureFfmpegAvailable()) {
                return new YouTubeResult(null, sourceId, 0, "ffmpeg not available", true, false);
            }

            String downloadUrl = (platform == PlatformDetector.Platform.YOUTUBE)
                ? "https://www.youtube.com/watch?v=" + sourceId
                : url;
            return downloadVodToCache(platform, downloadUrl, sourceId, targetHeight, sink);
        } catch (Exception e) {
            dbg("resolve: metadata error " + e.getMessage());

            Path cachedFile = findCachedFile(platformCacheDir, sourceId, targetHeight);
            if (cachedFile != null) {
                long durationMs = readCachedDuration(platformCacheDir, sourceId);
                URL_CACHE.put(cacheKey(sourceId, targetHeight), new ResolvedUrl(cachedFile.toString(), sourceId, System.currentTimeMillis(), durationMs));
                notifyCachedFileUsed(cachedFile, sink);
                dbg("resolve: metadata fallback to cached " + platform + " file for " + sourceId);
                return new YouTubeResult(cachedFile.toString(), sourceId, durationMs, null, false, false);
            }

            if (youtube) {
                String extractedVideoId = PlatformDetector.extractVideoId(url);

                Boolean liveHint = (extractedVideoId != null && !extractedVideoId.isBlank())
                    ? YouTubeLiveClient.checkLiveStatus(extractedVideoId)
                    : null;
                if (Boolean.TRUE.equals(liveHint)) {
                    try {
                        String directUrl = resolveDirectStreamUrl(url, targetHeight, true);
                        dbg("resolve: metadata fallback to direct YouTube live url (live hint)");
                        return new YouTubeResult(directUrl,
                            extractedVideoId != null ? extractedVideoId : sourceId,
                            0L, null, false, true);
                    } catch (Exception directError) {
                        dbg("resolve: live-hinted direct url failed " + directError.getMessage());
                        return new YouTubeResult(null,
                            extractedVideoId != null ? extractedVideoId : sourceId,
                            0, "Live resolution failed: " + directError.getMessage(), false, true);
                    }
                }

                try {
                    String directUrl = resolveDirectStreamUrl(url, targetHeight, true);
                    if (looksLikeYouTubeLiveStreamUrl(directUrl)) {
                        dbg("resolve: metadata fallback to direct YouTube live url (manifest heuristic)");
                        return new YouTubeResult(directUrl,
                            extractedVideoId != null ? extractedVideoId : sourceId,
                            0L, null, false, true);
                    }
                    dbg("resolve: direct YouTube url does not look live; continuing to VOD cache");
                } catch (Exception directError) {
                    dbg("resolve: pre-download direct YouTube live probe failed " + directError.getMessage());
                }

                if (extractedVideoId != null && !extractedVideoId.isBlank()) {
                    sourceId = extractedVideoId;
                    if (!YtdlpToolManager.ensureFfmpegAvailable()) {
                        return new YouTubeResult(null, sourceId, 0, "ffmpeg not available", true, false);
                    }
                    try {
                        dbg("resolve: metadata fallback to direct YouTube download for " + sourceId);
                        return downloadYoutubeToCache(sourceId, targetHeight, sink);
                    } catch (Exception downloadError) {
                        dbg("resolve: fallback download failed " + downloadError.getMessage());
                        e = downloadError;
                    }
                }

                try {
                    String directUrl = resolveDirectStreamUrl(url, targetHeight, true);
                    dbg("resolve: metadata fallback to direct YouTube live url");
                    return new YouTubeResult(directUrl, sourceId, 0L, null, false, true);
                } catch (Exception directError) {
                    dbg("resolve: fallback direct YouTube url failed " + directError.getMessage());
                    e = directError;
                }
            } else {
                try {
                    String directUrl = resolveDirectStreamUrl(url, targetHeight, false);
                    dbg("resolve: metadata fallback to direct " + platform + " url");
                    return new YouTubeResult(directUrl, sourceId, 0L, null, false, true);
                } catch (Exception directError) {
                    dbg("resolve: fallback direct " + platform + " url failed " + directError.getMessage());
                    e = directError;
                }
            }

            return new YouTubeResult(null, sourceId, 0, "Resolution failed: " + e.getMessage(), false, false);
        }
    }

    // ==================== VOD download ====================

    private static YouTubeResult downloadYoutubeToCache(String videoId, int preferredHeight, VideoPlayer.FrameSink sink) throws Exception {
        return downloadVodToCache(PlatformDetector.Platform.YOUTUBE,
                "https://www.youtube.com/watch?v=" + videoId,
                videoId,
                preferredHeight,
                sink);
    }

    /**
     * Generic VOD download pipeline. Runs {@code yt-dlp} against
     * {@code sourceUrl} and saves the resulting file under the platform's
     * cache directory using {@code sourceId} as the filename prefix.
     */
    private static YouTubeResult downloadVodToCache(PlatformDetector.Platform platform,
                                                    String sourceUrl,
                                                    String sourceId,
                                                    int preferredHeight,
                                                    VideoPlayer.FrameSink sink) throws Exception {
        int targetHeight = normalizeTargetHeight(preferredHeight);
        Path cacheDir = getPlatformCacheDir(platform);
        Files.createDirectories(cacheDir);
        String cachePrefix = buildCachePrefix(sourceId, targetHeight);
        deleteTempArtifacts(cacheDir, cachePrefix);

        Path outputBase = cacheDir.resolve(cachePrefix + ".%(ext)s");

        String selector = buildDownloadFormatSelector(targetHeight);
        long estimatedTotalBytes = 0L;

        List<String> command = new ArrayList<>();
        command.add(YtdlpToolManager.getYtdlpPath().toString());
        command.add("-f");
        command.add(selector);
        command.add("--merge-output-format");
        command.add("mkv");
        command.add("--force-overwrites");
        command.add("--match-filters");
        command.add("!is_live");
        command.add("--concurrent-fragments");
        command.add("4");
        command.add("--no-playlist");
        command.add("--no-warnings");
        command.add("--no-check-certificates");
        command.add("--no-cache-dir");
        command.add("--retries");
        command.add("3");
        command.add("--fragment-retries");
        command.add("5");
        command.add("--socket-timeout");
        command.add("15");
        command.add("--extractor-retries");
        command.add("2");
        command.add("--newline");
        command.add("--progress-template");
        command.add("download:CollinsYTProgress:%(progress.percent)s:%(progress.downloaded_bytes)s:%(progress.total_bytes)s:%(progress.total_bytes_estimate)s:%(progress.fragment_index)s:%(progress.fragment_count)s");
        command.add("--progress-template");
        command.add("download:fragment:CollinsYTProgress:%(progress.percent)s:%(progress.downloaded_bytes)s:%(progress.total_bytes)s:%(progress.total_bytes_estimate)s:%(progress.fragment_index)s:%(progress.fragment_count)s");
        command.add("--ffmpeg-location");
        command.add(YtdlpToolManager.getToolsDir().toString());
        command.add("--output");
        command.add(outputBase.toString());
        command.add("--print");
        command.add("before_dl:CollinsYTMeta:%(filesize)s:%(filesize_approx)s");
        command.add("--print");
        command.add("after_move:%(filepath)s");
        command.add("--print");
        command.add("%(duration)s");
        if (platform == PlatformDetector.Platform.YOUTUBE) {
            addOptionalYouTubeAuthArgs(command);
        }
        command.add(sourceUrl);

        dbg("downloadVodToCache: platform=" + platform + " selector=" + selector);
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
        if (sink != null) {
            String downloadingKey = switch (platform) {
                case YOUTUBE -> "collins.video.youtube_downloading";
                case RUTUBE -> "collins.video.rutube_downloading";
                case VK -> "collins.video.vk_downloading";
                case TWITCH -> "collins.video.downloading";
            };
            sink.onDownloadStart(downloadingKey);
        }

        Process p = pb.start();
        YtdlpToolManager.registerProcess(p, () -> deleteTempArtifacts(cacheDir, cachePrefix));
        StringBuilder output = new StringBuilder();
        String finalPath = null;
        long durationMs = 0L;
        AtomicLong totalEstimateBytes = new AtomicLong(Math.max(0L, estimatedTotalBytes));
        AtomicBoolean monitorRunning = new AtomicBoolean(sink != null);
        Thread progressMonitor = null;
        if (sink != null) {
            progressMonitor = new Thread(() -> monitorDownloadProgress(cacheDir, cachePrefix, totalEstimateBytes, monitorRunning, sink),
                "Collins-YTProgress-" + cachePrefix);
            progressMonitor.setDaemon(true);
            progressMonitor.start();
        }

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append('\n');
                String trimmed = line.trim();
                if (trimmed.startsWith("before_dl:CollinsYTMeta:")) {
                    updatePrintedDownloadSize(trimmed, totalEstimateBytes);
                    if (sink != null) {
                        long announcedBytes = totalEstimateBytes.get();
                        if (announcedBytes > 0) {
                            sink.onDownloadProgress(0, 0L, bytesToMb(announcedBytes));
                        }
                    }
                }
                if (sink != null) {
                    updateDownloadProgressFromYtdlp(trimmed, sink, totalEstimateBytes);
                }
                if (trimmed.startsWith("after_move:")) {
                    finalPath = trimmed.substring("after_move:".length()).trim();
                } else if (durationMs == 0L) {
                    durationMs = parseDuration(trimmed);
                }
            }
        }

        boolean finished;
        try {
            finished = p.waitFor(30, TimeUnit.MINUTES);
        } finally {
            YtdlpToolManager.unregisterProcess(p);
        }
        monitorRunning.set(false);
        if (progressMonitor != null) {
            progressMonitor.interrupt();
            try {
                progressMonitor.join(1500L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (!finished) {
            p.destroyForcibly();
            return new YouTubeResult(null, sourceId, 0, "yt-dlp timeout while downloading video", false, false);
        }

        if (p.exitValue() != 0) {
            String err = output.toString().trim();
            if (err.length() > 300) err = err.substring(0, 300) + "...";
            return new YouTubeResult(null, sourceId, 0, "yt-dlp download error: " + err, false, false);
        }

        Path finalFile = null;
        if (finalPath != null && !finalPath.isBlank()) {
            Path candidate = Path.of(finalPath);
            if (Files.isRegularFile(candidate)) {
                finalFile = candidate;
            }
        }
        if (finalFile == null) {
            finalFile = findCachedFile(cacheDir, sourceId, targetHeight);
        }
        if (finalFile == null) {
            return new YouTubeResult(null, sourceId, 0, "Downloaded file not found", false, false);
        }

        writeCachedDuration(cacheDir, sourceId, durationMs);
        URL_CACHE.put(cacheKey(sourceId, targetHeight), new ResolvedUrl(finalFile.toString(), sourceId, System.currentTimeMillis(), durationMs));
        notifyCachedFileUsed(finalFile, sink);
        dbg("downloadVodToCache: platform=" + platform + " cached file=" + finalFile);
        return new YouTubeResult(finalFile.toString(), sourceId, durationMs, null, false, false);
    }

    // ==================== yt-dlp metadata / direct URL ====================

    private static StreamMeta resolveStreamMeta(String url, boolean youtube) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(YtdlpToolManager.getYtdlpPath().toString());
        command.add("--print");
        command.add(META_PREFIX + "%(id)s\t%(duration)s\t%(is_live)s\t%(live_status)s");
        command.add("--skip-download");
        command.add("--no-playlist");
        command.add("--no-warnings");
        command.add("--no-check-certificates");
        command.add("--no-cache-dir");
        command.add("--quiet");
        command.add("--socket-timeout");
        command.add("10");
        command.add("--retries");
        command.add("1");
        command.add("--extractor-retries");
        command.add("1");
        if (youtube) {
            addOptionalYouTubeAuthArgs(command);
        } else {
            addOptionalTwitchAuthArgs(command);
        }
        command.add(url);

        YtdlpToolManager.ProcessResult result = YtdlpToolManager.runYtdlpCommand(command, 15, TimeUnit.SECONDS, "Collins-YTDLP-Meta");
        String output = result.output();
        StreamMeta meta = null;
        for (String line : output.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.startsWith(META_PREFIX)) {
                meta = parsePrintedStreamMeta(trimmed);
            }
        }

        if (result.timedOut()) {
            throw new Exception("yt-dlp metadata timeout");
        }
        if (result.exitCode() != 0) {
            String err = output.trim();
            if (err.length() > 300) {
                err = err.substring(0, 300) + "...";
            }
            throw new Exception("yt-dlp metadata failed: " + err);
        }

        if (meta == null) {
            throw new Exception("yt-dlp metadata is empty");
        }
        return meta;
    }

    private static String resolveDirectStreamUrl(String url, int preferredHeight, boolean youtube) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(YtdlpToolManager.getYtdlpPath().toString());
        command.add("-f");
        command.add(buildLiveFormatSelector(preferredHeight));
        if (!youtube) {
            command.add("-S");
            command.add(buildLiveFormatSort(preferredHeight));
        }
        command.add("-g");
        command.add("--no-playlist");
        command.add("--no-warnings");
        command.add("--no-check-certificates");
        command.add("--no-cache-dir");
        command.add("--socket-timeout");
        command.add("10");
        command.add("--retries");
        command.add("1");
        command.add("--extractor-retries");
        command.add("1");
        if (youtube) {
            addOptionalYouTubeAuthArgs(command);
        } else {
            addOptionalTwitchAuthArgs(command);
        }
        command.add(url);

        YtdlpToolManager.ProcessResult result = YtdlpToolManager.runYtdlpCommand(command, 15, TimeUnit.SECONDS, "Collins-YTDLP-Direct");
        String directUrl = null;
        String output = result.output();
        for (String line : output.split("\\R")) {
            String trimmed = line.trim();
            if (directUrl == null && (trimmed.startsWith("http://") || trimmed.startsWith("https://"))) {
                directUrl = trimmed;
            }
        }

        if (result.timedOut()) {
            throw new Exception("yt-dlp direct URL timeout");
        }
        if (result.exitCode() != 0 || directUrl == null || directUrl.isBlank()) {
            String err = output.trim();
            if (err.length() > 200) {
                err = err.substring(0, 200) + "...";
            }
            throw new Exception("yt-dlp direct URL failed: " + err);
        }

        return directUrl;
    }

    // ==================== Progress parsing ====================

    private static void notifyCachedFileUsed(Path file, VideoPlayer.FrameSink sink) {
        if (sink == null || file == null) return;
        try {
            sink.onCachedFileUsed(file.toString(), Files.size(file));
        } catch (Exception ignored) {
        }
    }

    private static void updateDownloadProgressFromYtdlp(String line, VideoPlayer.FrameSink sink, AtomicLong totalEstimateAtomic) {
        if (line == null || line.isBlank()) return;

        try {
            String clean = line.replaceAll("\\u001B\\[[;\\d]*m", "").trim();
            String payload = null;
            int progressIdx = clean.indexOf("CollinsYTProgress:");
            if (progressIdx >= 0) {
                payload = clean.substring(progressIdx + "CollinsYTProgress:".length());
            }
            if (payload != null) {
                String[] parts = payload.split(":", -1);
                double percentRaw = parts.length > 0 ? parseDoubleSafe(parts[0]) : 0.0;
                long downloadedBytes = parts.length > 1 ? parseLongSafe(parts[1]) : 0L;
                long totalBytes = parts.length > 2 ? parseLongSafe(parts[2]) : 0L;
                long totalEstimateBytes = parts.length > 3 ? parseLongSafe(parts[3]) : 0L;
                long fragmentIndex = parts.length > 4 ? parseLongSafe(parts[4]) : 0L;
                long fragmentCount = parts.length > 5 ? parseLongSafe(parts[5]) : 0L;

                long totalBytesFinal = totalBytes > 0 ? totalBytes : totalEstimateBytes;

                if (totalBytesFinal <= 0 && fragmentCount > 0 && fragmentIndex > 0 && downloadedBytes > 0) {
                    totalBytesFinal = Math.round((double) downloadedBytes * fragmentCount / fragmentIndex);
                }

                final long observedTotalBytes = totalBytesFinal;
                if (observedTotalBytes > 0 && totalEstimateAtomic != null) {
                    totalEstimateAtomic.updateAndGet(prev -> Math.max(prev, observedTotalBytes));
                }

                long downloadedMb = bytesToMb(downloadedBytes);
                long totalMb = bytesToMb(totalBytesFinal);
                int percent;
                if (percentRaw > 0.0) {
                    percent = (int) Math.round(percentRaw);
                } else if (fragmentCount > 0 && fragmentIndex > 0) {
                    percent = (int) Math.min(100L, Math.round((fragmentIndex * 100.0) / fragmentCount));
                } else if (totalBytesFinal > 0 && downloadedBytes > 0) {
                    percent = (int) Math.round((downloadedBytes * 100.0) / totalBytesFinal);
                } else {
                    percent = 0;
                }
                if (percent > 0 || downloadedMb > 0 || totalMb > 0) {
                    sink.onDownloadProgress(percent, downloadedMb, totalMb);
                    return;
                }
            }

            Matcher percentMatcher = DOWNLOAD_PERCENT_PATTERN.matcher(clean);
            if (!percentMatcher.matches()) return;

            int percent = (int) Math.round(Double.parseDouble(percentMatcher.group(1)));
            long downloadedMb = 0L;
            long totalMb = 0L;

            Matcher progressMatcher = DOWNLOAD_PROGRESS_PATTERN.matcher(clean);
            if (progressMatcher.matches()) {
                double totalValue = Double.parseDouble(progressMatcher.group(2));
                String unit = progressMatcher.group(3);
                totalMb = toMegabytes(totalValue, unit);
                downloadedMb = totalMb > 0 ? Math.max(0L, Math.round(totalMb * (percent / 100.0))) : 0L;
            } else {
                Matcher sizeMatcher = DOWNLOAD_SIZE_PATTERN.matcher(clean);
                if (sizeMatcher.matches()) {
                    double downloadedValue = Double.parseDouble(sizeMatcher.group(1));
                    String unit = sizeMatcher.group(2);
                    downloadedMb = toMegabytes(downloadedValue, unit);
                }
            }

            sink.onDownloadProgress(percent, downloadedMb, totalMb);
        } catch (Exception ignored) {
        }
    }

    private static long bytesToMb(long bytes) {
        if (bytes <= 0) return 0L;
        return Math.max(0L, Math.round(bytes / (1024.0 * 1024.0)));
    }

    private static long parseLongSafe(String raw) {
        if (raw == null || raw.isBlank() || "NA".equalsIgnoreCase(raw)) return 0L;
        try {
            return Long.parseLong(raw.trim());
        } catch (Exception e) {
            return 0L;
        }
    }

    private static double parseDoubleSafe(String raw) {
        if (raw == null || raw.isBlank() || "NA".equalsIgnoreCase(raw)) return 0.0;
        try {
            String clean = raw.trim().replace("%", "");
            if (clean.contains(",") && clean.contains(".")) {
                clean = clean.replace(",", "");
            } else {
                clean = clean.replace(",", ".");
            }
            return Double.parseDouble(clean);
        } catch (Exception e) {
            return 0.0;
        }
    }

    private static long toMegabytes(double value, String unit) {
        if (unit == null) return 0L;
        return switch (unit) {
            case "TiB" -> Math.max(1L, Math.round(value * 1024.0 * 1024.0));
            case "GiB" -> Math.max(1L, Math.round(value * 1024.0));
            case "KiB" -> Math.max(0L, Math.round(value / 1024.0));
            case "B" -> Math.max(0L, Math.round(value / (1024.0 * 1024.0)));
            default -> Math.max(1L, Math.round(value));
        };
    }

    // ==================== Format selectors ====================

    private static String buildDownloadFormatSelector(int preferredHeight) {
        return "bestvideo[height<=" + preferredHeight + "][fps<=60][vcodec^=avc1]+bestaudio[acodec^=mp4a]"
            + "/bestvideo[height<=" + preferredHeight + "][fps<=60][ext=mp4]+bestaudio[ext=m4a]"
            + "/bestvideo[height<=" + preferredHeight + "][fps<=60][vcodec!*=av01]+bestaudio"
            + "/bestvideo[height<=" + preferredHeight + "]+bestaudio"
            + "/best[height<=" + preferredHeight + "][fps<=60]"
            + "/best[height<=" + preferredHeight + "]"
            + "/best";
    }

    private static String buildLiveFormatSelector(int preferredHeight) {
        return "best[height<=" + preferredHeight + "][protocol*=m3u8]"
            + "/best[height<=" + preferredHeight + "]"
            + "/best";
    }

    private static String buildLiveFormatSort(int preferredHeight) {
        return "res:" + normalizeTargetHeight(preferredHeight) + ",fps";
    }

    // ==================== Auth args ====================

    private static void addOptionalYouTubeAuthArgs(List<String> command) {
        Path cookies = YtdlpToolManager.getToolsDir().resolve("youtube.cookies.txt");
        if (Files.isRegularFile(cookies)) {
            command.add("--cookies");
            command.add(cookies.toString());
        } else {
            String cookiesFromBrowser = readOptionalTrimmed(YtdlpToolManager.getToolsDir().resolve("youtube.cookies-from-browser.txt"));
            if (cookiesFromBrowser != null && !cookiesFromBrowser.isBlank()) {
                command.add("--cookies-from-browser");
                command.add(cookiesFromBrowser);
            }
        }

        String extractorArgs = readOptionalTrimmed(YtdlpToolManager.getToolsDir().resolve("youtube.extractor_args.txt"));
        if (extractorArgs != null && !extractorArgs.isBlank()) {
            command.add("--extractor-args");
            command.add(extractorArgs);
        } else {
            command.add("--extractor-args");
            command.add("youtube:player_client=default,tv_simply,android_vr");
        }
    }

    private static void addOptionalTwitchAuthArgs(List<String> command) {
        Path cookies = YtdlpToolManager.getToolsDir().resolve("twitch.cookies.txt");
        if (Files.isRegularFile(cookies)) {
            command.add("--cookies");
            command.add(cookies.toString());
        } else {
            String cookiesFromBrowser = readOptionalTrimmed(YtdlpToolManager.getToolsDir().resolve("twitch.cookies-from-browser.txt"));
            if (cookiesFromBrowser != null && !cookiesFromBrowser.isBlank()) {
                command.add("--cookies-from-browser");
                command.add(cookiesFromBrowser);
            }
        }
    }

    private static String readOptionalTrimmed(Path path) {
        try {
            if (!Files.isRegularFile(path)) return null;
            return Files.readString(path).trim();
        } catch (Exception ignored) {
            return null;
        }
    }

    // ==================== Helpers ====================

    private static int normalizeTargetHeight(int preferredHeight) {
        return Math.max(360, Math.min(2160, preferredHeight));
    }

    private static String cacheKey(String videoId, int preferredHeight) {
        return videoId + "@" + normalizeTargetHeight(preferredHeight);
    }

    private static String buildCachePrefix(String videoId, int preferredHeight) {
        return videoId + "." + normalizeTargetHeight(preferredHeight) + "p";
    }

    private static boolean looksLikeYouTubeLiveStreamUrl(String url) {
        if (url == null || url.isBlank()) return false;
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.contains("yt_live_broadcast")
            || lower.contains("/live/1/")
            || lower.contains("source/yt_live")
            || (lower.contains("manifest.googlevideo.com") && lower.contains("live/1"))
            || (lower.contains(".m3u8") && lower.contains("yt_live"));
    }

    private static StreamMeta parsePrintedStreamMeta(String line) {
        String payload = line.substring(META_PREFIX.length());
        String[] parts = payload.split("\t", -1);
        String sourceId = parts.length > 0 ? blankToNull(parts[0]) : null;
        String durationRaw = parts.length > 1 ? parts[1] : "";
        String isLiveRaw = parts.length > 2 ? parts[2] : "";
        String liveStatusRaw = parts.length > 3 ? parts[3] : "";

        boolean live = Boolean.parseBoolean(isLiveRaw)
            || "is_live".equalsIgnoreCase(liveStatusRaw)
            || "post_live".equalsIgnoreCase(liveStatusRaw);
        long durationMs = live ? 0L : parseDurationToken(durationRaw);
        return new StreamMeta(sourceId, durationMs, live);
    }

    // ==================== Cache file management ====================

    private static int qualityDistance(Path path, int preferredHeight) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        int requested = normalizeTargetHeight(preferredHeight);
        int quality = extractCachedQuality(name);

        if (quality <= 0) {
            return 10_000 + Math.abs(requested - YouTubeQuality.DEFAULT);
        }
        if (quality > requested) {
            return 5_000 + (quality - requested);
        }
        return requested - quality;
    }

    private static int extractCachedQuality(String name) {
        try {
            Matcher matcher = Pattern.compile("\\.(\\d{3,4})p\\.[^.]+$").matcher(name);
            if (!matcher.find()) {
                return 0;
            }
            return Integer.parseInt(matcher.group(1));
        } catch (Exception e) {
            return 0;
        }
    }

    private static Path findCachedFile(Path cacheDir, String sourceId, int preferredHeight) {
        try {
            if (cacheDir == null || !Files.isDirectory(cacheDir)) return null;
            String exactPrefix = buildCachePrefix(sourceId, preferredHeight) + ".";
            try (var stream = Files.list(cacheDir)) {
                Path exact = stream
                    .filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().startsWith(exactPrefix))
                    .filter(YouTubeResolver::isCompletedYoutubeMediaFile)
                    .sorted(Comparator.comparingLong(YouTubeResolver::safeLastModified).reversed())
                    .findFirst()
                    .orElse(null);
                if (exact != null) {
                    return exact;
                }
            }

            if (normalizeTargetHeight(preferredHeight) != YouTubeQuality.DEFAULT) {
                return null;
            }

            String legacyPrefix = sourceId + ".";
            try (var stream = Files.list(cacheDir)) {
                return stream
                    .filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString();
                        return name.startsWith(legacyPrefix) && extractCachedQuality(name.toLowerCase(Locale.ROOT)) == 0;
                    })
                    .filter(YouTubeResolver::isCompletedYoutubeMediaFile)
                    .sorted(Comparator.comparingLong(YouTubeResolver::safeLastModified).reversed())
                    .findFirst()
                    .orElse(null);
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static long readCachedDuration(Path cacheDir, String sourceId) {
        try {
            Path path = cacheDir.resolve(sourceId + ".duration.txt");
            if (!Files.isRegularFile(path)) return 0L;
            return Long.parseLong(Files.readString(path).trim());
        } catch (Exception e) {
            return 0L;
        }
    }

    private static void writeCachedDuration(Path cacheDir, String sourceId, long durationMs) {
        if (durationMs <= 0) return;
        try {
            Files.createDirectories(cacheDir);
            Files.writeString(cacheDir.resolve(sourceId + ".duration.txt"), Long.toString(durationMs));
        } catch (Exception ignored) {
        }
    }

    // ==================== Duration parsing ====================

    private static long parseDuration(String duration) {
        if (duration == null || duration.isBlank()) return 0;

        try {
            String[] parts = duration.split(":");
            long seconds = 0;

            if (parts.length == 1) {
                double rawSeconds = Double.parseDouble(parts[0]);
                seconds = Math.round(rawSeconds);
            } else if (parts.length == 2) {
                seconds = Long.parseLong(parts[0]) * 60 + Math.round(Double.parseDouble(parts[1]));
            } else if (parts.length == 3) {
                seconds = Long.parseLong(parts[0]) * 3600
                    + Long.parseLong(parts[1]) * 60
                    + Math.round(Double.parseDouble(parts[2]));
            }

            return seconds * 1000;
        } catch (Exception e) {
            return 0;
        }
    }

    private static long parseDurationToken(String token) {
        if (token == null || token.isBlank() || "NA".equalsIgnoreCase(token)) {
            return 0L;
        }
        try {
            return Math.max(0L, Math.round(Double.parseDouble(token.trim()) * 1000.0));
        } catch (Exception e) {
            return 0L;
        }
    }

    // ==================== Misc helpers ====================

    private static String blankToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean isCompletedYoutubeMediaFile(Path path) {
        if (path == null) return false;
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".txt") || name.endsWith(".json") || name.endsWith(".description")) return false;
        if (name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png") || name.endsWith(".webp")) return false;
        if (name.endsWith(".tmp") || name.endsWith(".temp") || name.endsWith(".ytdl") || name.contains(".part")) return false;
        return name.endsWith(".mp4")
            || name.endsWith(".mkv")
            || name.endsWith(".webm")
            || name.endsWith(".mov")
            || name.endsWith(".m4v");
    }

    private static long safeLastModified(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (Exception e) {
            return Long.MIN_VALUE;
        }
    }

    private static void deleteTempArtifacts(Path cacheDir, String cachePrefix) {
        try {
            if (cacheDir == null || !Files.isDirectory(cacheDir)) return;
            try (var stream = Files.list(cacheDir)) {
                stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().startsWith(cachePrefix + "."))
                    .filter(path -> !isCompletedYoutubeMediaFile(path))
                    .forEach(path -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (Exception ignored) {
                        }
                    });
            }
        } catch (Exception ignored) {
        }
    }

    private static void updatePrintedDownloadSize(String line, AtomicLong totalEstimateBytes) {
        if (line == null || totalEstimateBytes == null) return;
        String payload = line.substring("before_dl:CollinsYTMeta:".length());
        String[] parts = payload.split(":", -1);
        long exactBytes = parts.length > 0 ? parseLongSafe(parts[0]) : 0L;
        long estimatedBytes = parts.length > 1 ? parseLongSafe(parts[1]) : 0L;
        long totalBytes = exactBytes > 0 ? exactBytes : estimatedBytes;
        if (totalBytes > 0) {
            totalEstimateBytes.set(totalBytes);
        }
    }

    private static void monitorDownloadProgress(Path cacheDir, String cachePrefix,
                                                AtomicLong totalEstimateBytes,
                                                AtomicBoolean running, VideoPlayer.FrameSink sink) {
        long lastBytes = -1L;
        while (running.get()) {
            try {
                long downloadedBytes = measureDownloadBytes(cacheDir, cachePrefix);
                if (downloadedBytes > 0 && downloadedBytes != lastBytes) {
                    lastBytes = downloadedBytes;
                    long totalBytes = totalEstimateBytes.get();
                    if (totalBytes > 0 && downloadedBytes > totalBytes) {
                        downloadedBytes = totalBytes;
                    }
                    long downloadedMb = bytesToMb(downloadedBytes);
                    long totalMb = bytesToMb(totalBytes);
                    int percent = totalBytes > 0
                        ? (int) Math.max(0L, Math.min(100L, Math.round((downloadedBytes * 100.0) / totalBytes)))
                        : 0;
                    sink.onDownloadProgress(percent, downloadedMb, totalMb);
                }
                Thread.sleep(750L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception ignored) {
            }
        }
    }

    private static long measureDownloadBytes(Path cacheDir, String cachePrefix) {
        long total = 0L;
        try {
            if (cacheDir == null || !Files.isDirectory(cacheDir)) return 0L;
            try (var stream = Files.list(cacheDir)) {
                total = stream
                    .filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().startsWith(cachePrefix + "."))
                    .filter(path -> !path.getFileName().toString().endsWith(".txt"))
                    .filter(path -> !path.getFileName().toString().endsWith(".json"))
                    .filter(path -> !path.getFileName().toString().endsWith(".description"))
                    .mapToLong(path -> {
                        try {
                            return Files.size(path);
                        } catch (Exception e) {
                            return 0L;
                        }
                    })
                    .sum();
            }
        } catch (Exception ignored) {
            return 0L;
        }
        return total;
    }

    // ==================== Cache directory resolution ====================

    private static Path getPlatformCacheDir(PlatformDetector.Platform platform) {
        String sub = platform != null ? platform.cacheSubdir : "youtube";
        try {
            return FabricLoader.getInstance().getGameDir().resolve("collins-cache").resolve(sub);
        } catch (Exception e) {
            return Path.of("collins-cache", sub);
        }
    }

    // ==================== Live JSON detection ====================

    @SuppressWarnings("unused")
    private static boolean isLiveJson(String json) {
        Matcher isLiveMatcher = IS_LIVE_PATTERN.matcher(json);
        if (isLiveMatcher.find() && Boolean.parseBoolean(isLiveMatcher.group(1))) {
            return true;
        }

        Matcher liveStatusMatcher = LIVE_STATUS_PATTERN.matcher(json);
        if (!liveStatusMatcher.find()) {
            return false;
        }

        String status = liveStatusMatcher.group(1);
        return "is_live".equalsIgnoreCase(status) || "post_live".equalsIgnoreCase(status);
    }
}
