package org.sawiq.collins.fabric.client.video.screen;

/**
 * Encapsulates all download-related state for a {@link VideoScreen}:
 * progress tracking, platform label detection, phase normalization,
 * and cached-file metadata.
 *
 * <p>Extracted from {@link VideoScreen} to separate the download
 * lifecycle from playback timing and frame buffering.</p>
 */
public final class DownloadState {

    private static final boolean DEBUG = false;

    private volatile boolean downloading = false;
    private volatile int downloadPercent = 0;
    private volatile long downloadedMb = 0;
    private volatile long downloadTotalMb = 0;
    private volatile long downloadStartWallMs = 0;
    private volatile boolean resolvingPlatformVideo = false;
    private volatile boolean downloadingYtdlp = false;
    private volatile boolean downloadingPlatformVideo = false;
    private volatile boolean downloadProgressReceived = false;
    private volatile String downloadPhase = "";

    /**
     * Display label of the platform that the current download belongs to
     * (e.g. {@code "YouTube"}, {@code "RuTube"}, {@code "VK"}). Empty
     * string when no platform-specific phase is active. The HUD feeds
     * this into the {@code text.collins.platform.*} lang strings as the
     * first {@code %s} placeholder.
     */
    private volatile String platformLabel = "";

    private volatile String cachedFilePath = null;
    private volatile long cachedFileSizeBytes = 0;

    // ==================== Lifecycle ====================

    void onDownloadStart(String message) {
        String phase = normalizeDownloadPhase(message);
        boolean samePhase = downloading && phase.equals(downloadPhase);

        this.downloading = true;
        if (!samePhase) {
            this.downloadPercent = 0;
            this.downloadedMb = 0;
            this.downloadTotalMb = 0;
            this.downloadProgressReceived = false;
            this.downloadStartWallMs = System.currentTimeMillis();
        }

        if (message != null) {
            this.platformLabel = extractPlatformLabel(message);
            boolean hasPlatform = !this.platformLabel.isEmpty();
            this.resolvingPlatformVideo = hasPlatform;
            this.downloadingYtdlp = message.contains("ytdlp");
            this.downloadingPlatformVideo = hasPlatform && message.contains("_downloading");
        } else {
            this.platformLabel = "";
            this.resolvingPlatformVideo = false;
            this.downloadingYtdlp = false;
            this.downloadingPlatformVideo = false;
        }
        this.downloadPhase = phase;
    }

    void onDownloadProgress(int percent, long downloadedMb, long totalMb) {
        this.downloadPercent = Math.max(this.downloadPercent, Math.max(0, percent));
        this.downloadedMb = Math.max(this.downloadedMb, Math.max(0L, downloadedMb));
        this.downloadTotalMb = Math.max(this.downloadTotalMb, Math.max(0L, totalMb));
        this.downloadProgressReceived = true;
    }

    void onDownloadComplete() {
        // Keep the last download status until playback clock starts.
    }

    void onCachedFileUsed(String cachedFilePath, long fileSizeBytes) {
        this.cachedFilePath = cachedFilePath;
        this.cachedFileSizeBytes = fileSizeBytes;
        if (DEBUG) System.out.println("[CollinsScreen] onCachedFileUsed: path=" + cachedFilePath + " size=" + (fileSizeBytes / (1024L * 1024L)) + "MB");
    }

    // ==================== Reset ====================

    void reset() {
        this.downloading = false;
        this.downloadPercent = 0;
        this.downloadedMb = 0;
        this.downloadTotalMb = 0;
        this.downloadStartWallMs = 0;
        this.resolvingPlatformVideo = false;
        this.downloadingYtdlp = false;
        this.downloadingPlatformVideo = false;
        this.downloadProgressReceived = false;
        this.downloadPhase = "";
        this.platformLabel = "";
    }

    void clearCachedFileInfo() {
        this.cachedFilePath = null;
        this.cachedFileSizeBytes = 0;
    }

    // ==================== Getters ====================

    boolean isDownloading() { return downloading; }
    int getDownloadPercent() { return downloadPercent; }
    long getDownloadedMb() { return downloadedMb; }
    long getDownloadTotalMb() { return downloadTotalMb; }
    boolean isResolvingPlatformVideo() { return resolvingPlatformVideo; }
    boolean isDownloadingYtdlp() { return downloadingYtdlp; }
    boolean isDownloadingPlatformVideo() { return downloadingPlatformVideo; }
    boolean hasDownloadProgressReceived() { return downloadProgressReceived; }
    String getPlatformLabel() { return platformLabel; }
    String getDownloadPhase() { return downloadPhase; }
    long getDownloadStartWallMs() { return downloadStartWallMs; }
    void setDownloadStartWallMs(long ms) { this.downloadStartWallMs = ms; }

    String getCachedFilePath() { return cachedFilePath; }
    long getCachedFileSizeMb() { return cachedFileSizeBytes / (1024L * 1024L); }
    boolean hasCachedFile() { return cachedFilePath != null && !cachedFilePath.isEmpty(); }

    // ==================== Static helpers ====================

    /**
     * Returns the display label for the platform encoded in the given
     * download message, or an empty string for messages that don't name
     * a platform (generic downloads, yt-dlp installer, etc.).
     */
    static String extractPlatformLabel(String message) {
        if (message == null) return "";
        if (message.contains("youtube")) return "YouTube";
        if (message.contains("rutube")) return "RuTube";
        if (message.contains("vk_")) return "VK";
        return "";
    }

    static String normalizeDownloadPhase(String message) {
        if (message == null || message.isBlank()) {
            return "";
        }
        if (message.contains("_downloading")) {
            if (message.contains("rutube")) return "rutube_download";
            if (message.contains("vk_")) return "vk_download";
            return "youtube_download";
        }
        if (message.contains("ytdlp")) {
            return "youtube_ytdlp";
        }
        if (message.contains("rutube")) return "rutube_prepare";
        if (message.contains("vk_")) return "vk_prepare";
        if (message.contains("youtube")) return "youtube_prepare";
        return "generic";
    }
}
