package org.sawiq.collins.fabric.client.video.screen;

import org.sawiq.collins.fabric.client.video.source.YouTubeQuality;

import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;
import org.sawiq.collins.fabric.client.config.CollinsClientConfig;
import org.sawiq.collins.fabric.client.state.ScreenState;

public final class VideoScreen implements VideoPlayer.FrameSink {

    private static final boolean DEBUG = false;

    private static final long OUT_OF_RADIUS_GRACE_MS = 15_000L;
    private static final long RADIUS_AUDIO_HYSTERESIS_MS = 250L;
    private static final long ENDED_DISPLAY_DURATION_MS = 5000L;

    private ScreenState state;

    private VideoPlayer player;

    private volatile boolean started = false;
    private String startedUrl = "";
    private float lastGain = -1f;

    private volatile long durationMs = 0;
    private volatile boolean liveStream = false;

    private volatile boolean ended = false;
    private volatile String endedUrl = "";
    private volatile long endedAtMs = 0;

    private volatile long lastInRadiusAtMs = 0;
    private volatile boolean pausedByRadius = false;
    private volatile boolean mutedByRadius = false;
    private volatile long outOfRadiusSinceMs = 0;

    private final DownloadState downloadState = new DownloadState();
    private final FrameBuffer frameBuffer;
    private final PlaybackClock clock = new PlaybackClock();

    public VideoScreen(ScreenState state) {
        this.state = state;
        this.frameBuffer = new FrameBuffer(state.name());
    }

    public ScreenState state() { return state; }

    public void updateState(ScreenState newState) {
        ScreenState old = this.state;
        this.state = newState;

        if (old == null || newState == null) return;

        String ou = old.url();
        String nu = newState.url();

        if (!old.playing() && newState.playing()) {
            resetForNewVideo();
            return;
        }

        if (ou != null && nu != null && !ou.equals(nu) && newState.playing()) {
            resetForNewVideo();
            return;
        }

        if (old.youtubeQuality() != newState.youtubeQuality() && newState.playing()) {
            resetForNewVideo();
            return;
        }

        if (!started) return;
        if (!old.playing() || !newState.playing()) return;

        long db = Math.abs(newState.basePosMs() - old.basePosMs());
        long ds = Math.abs(newState.startEpochMs() - old.startEpochMs());

        if (db > 250L || ds > 250L) {
            if (ended && endedUrl.equals(newState.url()) && !newState.loop()) {
                return;
            }
            ended = false;
            endedUrl = "";
            endedAtMs = 0;
            if (player != null) {
                player.stop();
            }
            started = false;
            startedUrl = "";
        }
    }

    private void resetForNewVideo() {
        ended = false;
        endedUrl = "";
        endedAtMs = 0;
        durationMs = 0;
        liveStream = false;
        clock.clearResyncCooldown();
        downloadState.clearCachedFileInfo();
        downloadState.reset();
        clock.reset();
        if (player != null) {
            player.stop();
        }
        started = false;
        startedUrl = "";
    }

    public boolean hasTexture() { return frameBuffer.hasTexture(); }

    public Identifier textureId() { return frameBuffer.textureId(); }

    public boolean isYuvMode() { return frameBuffer.isYuvMode(); }

    public boolean hasYuvTextures() { return frameBuffer.hasYuvTextures(); }

    public int yTexId() { return frameBuffer.yTexId(); }
    public int uTexId() { return frameBuffer.uTexId(); }
    public int vTexId() { return frameBuffer.vTexId(); }

    public void tickPlayback(Vec3d playerPos, int radiusBlocks, float globalVolume, long serverNowMs) {
        // 1) Apply pending stop / init from decoder thread
        if (frameBuffer.consumePendingStop()) {
            applyPendingStop();
        }
        frameBuffer.applyPendingInit();

        CollinsClientConfig cfg = CollinsClientConfig.get();

        if (!cfg.renderVideo) {
            stop();
            return;
        }

        if (state.url() == null || state.url().isEmpty() || !state.playing()) {
            stop();
            return;
        }

        // 2) Hear radius management
        boolean inRadius = isInHearRadius(playerPos, radiusBlocks);
        long nowMs = System.currentTimeMillis();

        boolean justResumedFromRadiusPause = false;
        if (inRadius) {
            if (pausedByRadius && outOfRadiusSinceMs > 0 && (nowMs - outOfRadiusSinceMs) > 500L) {
                justResumedFromRadiusPause = true;
            }

            lastInRadiusAtMs = nowMs;
            pausedByRadius = false;
            outOfRadiusSinceMs = 0;

            if (mutedByRadius) {
                mutedByRadius = false;
                lastGain = -1f;
            }
        } else {
            pausedByRadius = true;

            if (outOfRadiusSinceMs == 0) outOfRadiusSinceMs = nowMs;

            if (player != null) {
                if (!mutedByRadius && (nowMs - outOfRadiusSinceMs) >= RADIUS_AUDIO_HYSTERESIS_MS) {
                    player.setGain(0f);
                    mutedByRadius = true;
                }
            }

            if (started && (nowMs - lastInRadiusAtMs) <= OUT_OF_RADIUS_GRACE_MS) {
                clock.freeze(clock.currentVideoPosMs(state, serverNowMs, liveStream, durationMs), durationMs);
                return;
            }

            stop();
            return;
        }

        long posMs = clock.currentVideoPosMs(state, serverNowMs, liveStream, durationMs);
        if (!liveStream && !state.loop() && durationMs > 0 && posMs >= durationMs) {
            ended = true;
            endedUrl = state.url();
            if (endedAtMs == 0) endedAtMs = System.currentTimeMillis();
        }
        float gain = Math.max(0f, globalVolume) * Math.max(0f, state.volume()) * cfg.localVolumeMultiplier();

        if (player == null) player = new VideoPlayer(this);

        if (justResumedFromRadiusPause && started) {
            clock.clearResyncCooldown();
            hardResync(posMs, gain);
            return;
        }

        if (ended && endedUrl.equals(state.url())) {
            if (player != null && player.isRunning()) {
                player.stop();
            }
            if (player != null) {
                player.setGain(0f);
            }
            started = false;
            startedUrl = "";
            clock.clearDisplay();
            frameBuffer.clearTexture();
            return;
        }

        if (clock.shouldHardResync(state, serverNowMs, liveStream, started, ended,
                downloadState.isDownloading(), clock.isDisplayFrozen(), player != null && player.isRunning(), durationMs)) {
            hardResync(posMs, gain);
            return;
        }

        if (clock.shouldRestartLiveStream(liveStream, started, downloadState.isDownloading(),
                ended, player != null && player.isRunning(), nowMs)) {
            restartLiveStream(gain, nowMs);
            return;
        }

        if (!started || !startedUrl.equals(state.url())) {
            started = true;
            startedUrl = state.url();
            clock.onPlaybackStart(nowMs);
            ended = false;
            endedUrl = "";
            endedAtMs = 0;
            lastGain = gain;
            clock.freeze(posMs, durationMs);
            clock.clearDisplay();
            player.start(state.url(), state.blocksW(), state.blocksH(), state.loop(), posMs, gain, effectiveYoutubeHeight());
            return;
        }

        if (Math.abs(gain - lastGain) > 0.001f) {
            lastGain = gain;
            player.setGain(gain);
        }
    }

    public void renderPlayback() {
        if (!started) return;
        if (!CollinsClientConfig.get().renderVideo) return;
        if (pausedByRadius) return;

        long displayedTs = frameBuffer.uploadPendingFrame(liveStream);
        if (displayedTs >= 0) {
            // If we just finished buffering and this is the first frame,
            // unfreeze the display clock
            if (clock.isDisplayFrozen() && frameBuffer.getPlaybackStartNs() > 0) {
                clock.unfreezeWithClock(frameBuffer.getPlaybackStartNs(),
                        clock.getDisplayFrozenPosMs(),
                        downloadState.getDownloadStartWallMs(),
                        durationMs);
                downloadState.setDownloadStartWallMs(0);
            }
        }
    }

    private boolean isInHearRadius(Vec3d playerPos, int radiusBlocks) {
        if (playerPos == null) return false;
        if (radiusBlocks <= 0) return true;

        double cx = (state.minX() + state.maxX() + 1) * 0.5;
        double cy = (state.minY() + state.maxY() + 1) * 0.5;
        double cz = (state.minZ() + state.maxZ() + 1) * 0.5;

        double dx = playerPos.x - cx;
        double dy = playerPos.y - cy;
        double dz = playerPos.z - cz;

        double r = (double) radiusBlocks;
        return (dx * dx + dy * dy + dz * dz) <= (r * r);
    }

    private void applyPendingStop() {
        boolean preserveEnded = ended && endedUrl.equals(state.url()) && !state.loop();

        started = false;
        startedUrl = "";
        lastGain = -1f;
        liveStream = false;

        frameBuffer.reset();
        downloadState.reset();

        if (!preserveEnded) {
            clock.clearDisplay();
            ended = false;
            endedUrl = "";
            endedAtMs = 0;
        }

        lastInRadiusAtMs = 0;
        pausedByRadius = false;
        mutedByRadius = false;
        outOfRadiusSinceMs = 0;
    }

    private void hardResync(long posMs, float gain) {
        clock.markHardResync();
        if (player != null) {
            player.stop();
        }
        started = false;
        startedUrl = "";
        ended = false;
        endedUrl = "";
        endedAtMs = 0;
        clock.freeze(posMs, durationMs);
        clock.setDisplayStartPosMs(clock.getDisplayFrozenPosMs());
        lastGain = gain;
    }

    private void restartLiveStream(float gain, long nowMs) {
        clock.markLiveRestart(nowMs);
        if (player != null) {
            player.stop();
        }
        started = false;
        startedUrl = "";
        clock.freeze(0L, durationMs);
        clock.clearDisplay();
        lastGain = gain;
    }

    private int effectiveYoutubeHeight() {
        CollinsClientConfig cfg = CollinsClientConfig.get();
        return YouTubeQuality.resolveEffectiveHeight(state.blocksH(), state.youtubeQuality(), cfg.youtubeMaxQuality);
    }

    public long durationMs() {
        return durationMs;
    }

    public boolean isLiveStream() {
        return liveStream;
    }

    public void stop() {
        if (player != null) player.stop();

        started = false;
        startedUrl = "";
        lastGain = -1f;

        frameBuffer.reset();
        clock.reset();
        liveStream = false;
        downloadState.reset();

        mutedByRadius = false;
        outOfRadiusSinceMs = 0;

        frameBuffer.clearTexture();
    }

    // ==================== FrameSink: decoder thread callbacks ====================

    @Override
    public void initVideo(int videoW, int videoH, int targetW, int targetH, double fps) {
        frameBuffer.initVideo(videoW, videoH, targetW, targetH, fps);
    }

    @Override
    public void onDuration(long durationMs) {
        long d = Math.max(0L, durationMs);
        long max = 12L * 60L * 60L * 1000L;
        if (d > max) d = 0L;
        this.durationMs = d;
    }

    @Override
    public void onLiveStatus(boolean live) {
        this.liveStream = live;
        if (live) {
            this.durationMs = 0L;
            this.ended = false;
            this.endedUrl = "";
            this.endedAtMs = 0L;
        }
    }

    @Override
    public void onEnded(long durationMs) {
        long d = durationMs > 0 ? durationMs : this.durationMs;
        if (d > 0) this.durationMs = d;

        this.ended = true;
        this.endedUrl = startedUrl;
        this.endedAtMs = System.currentTimeMillis();

        clock.freeze(this.durationMs, durationMs);
        clock.clearDisplay();
        downloadState.reset();
    }

    @Override
    public void onFrame(int[] abgr, int w, int h, long timestampUs) {
        clock.onVideoFrame();
        frameBuffer.onFrame(abgr, w, h, timestampUs, CollinsClientConfig.get().renderVideo);
    }

    @Override
    public void onFrameYuv(byte[] y, byte[] u, byte[] v, int w, int h, long timestampUs) {
        clock.onVideoFrame();
        frameBuffer.onFrameYuv(y, u, v, w, h, timestampUs, CollinsClientConfig.get().renderVideo);
    }

    @Override
    public void onStop() {
        frameBuffer.onStop();
    }

    @Override
    public void onPlaybackClockStart(long wallStartNs) {
        frameBuffer.setPlaybackStartNs(wallStartNs);
        clock.unfreezeWithClock(wallStartNs, clock.getDisplayFrozenPosMs(),
                downloadState.getDownloadStartWallMs(), durationMs);
        downloadState.setDownloadStartWallMs(0);
        downloadState.reset();
    }

    @Override
    public boolean canAcceptFrame() {
        return frameBuffer.canAcceptFrame();
    }

    @Override
    public int[] borrowBuffer() {
        return frameBuffer.borrowBuffer();
    }

    @Override
    public void returnBuffer(int[] buf) {
        frameBuffer.returnBuffer(buf);
    }

    @Override
    public byte[][] borrowYuvBuffers() {
        return frameBuffer.borrowYuvBuffers();
    }

    @Override
    public void returnYuvBuffers(byte[][] yuv) {
        frameBuffer.returnYuvBuffers(yuv);
    }

    @Override
    public boolean isBufferReady() {
        return frameBuffer.isBufferReady(CollinsClientConfig.get().renderVideo);
    }

    // ==================== Download state delegation ====================

    @Override
    public void onDownloadStart(String message) {
        downloadState.onDownloadStart(message);
    }

    @Override
    public void onDownloadProgress(int percent, long downloadedMb, long totalMb) {
        downloadState.onDownloadProgress(percent, downloadedMb, totalMb);
    }

    @Override
    public void onDownloadComplete() {
        downloadState.onDownloadComplete();
    }

    public boolean isDownloading() { return downloadState.isDownloading(); }
    public int getDownloadPercent() { return downloadState.getDownloadPercent(); }
    public long getDownloadedMb() { return downloadState.getDownloadedMb(); }
    public long getDownloadTotalMb() { return downloadState.getDownloadTotalMb(); }
    public boolean isResolvingPlatformVideo() { return downloadState.isResolvingPlatformVideo(); }
    public boolean isDownloadingYtdlp() { return downloadState.isDownloadingYtdlp(); }
    public boolean isDownloadingPlatformVideo() { return downloadState.isDownloadingPlatformVideo(); }
    public boolean hasDownloadProgressReceived() { return downloadState.hasDownloadProgressReceived(); }
    public String getPlatformLabel() { return downloadState.getPlatformLabel(); }

    @Override
    public void onCachedFileUsed(String cachedFilePath, long fileSizeBytes) {
        downloadState.onCachedFileUsed(cachedFilePath, fileSizeBytes);
    }

    public String getCachedFilePath() { return downloadState.getCachedFilePath(); }
    public long getCachedFileSizeMb() { return downloadState.getCachedFileSizeMb(); }
    public boolean hasCachedFile() { return downloadState.hasCachedFile(); }

    // ==================== Position / ended ====================

    public long currentPosMs(long serverNowMs) {
        return clock.currentVideoPosMs(state, serverNowMs, liveStream, durationMs);
    }

    public long currentPosMsForDisplay(long serverNowMs) {
        return clock.currentPosMsForDisplay(state, serverNowMs, liveStream, durationMs,
                downloadState.isDownloading(), started, ended, frameBuffer);
    }

    public boolean isEnded() {
        if (!ended) return false;
        if (endedAtMs > 0 && System.currentTimeMillis() - endedAtMs > ENDED_DISPLAY_DURATION_MS) {
            return false;
        }
        return true;
    }

    public boolean hasEnded() { return ended; }

    public int texW() { return frameBuffer.texW(); }
    public int texH() { return frameBuffer.texH(); }
}
