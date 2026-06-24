package org.sawiq.collins.fabric.client.video.screen;

import org.sawiq.collins.fabric.client.state.ScreenState;

/**
 * Manages playback timing for a {@link VideoScreen}: display position
 * tracking, drift detection, hard resync, and live-stream stall recovery.
 *
 * <p>Extracted from {@link VideoScreen} to separate timing logic from
 * frame buffering and download state.</p>
 */
public final class PlaybackClock {

    private static final long DRIFT_RESYNC_THRESHOLD_MS = 1_500L;
    private static final long DRIFT_RESYNC_COOLDOWN_MS = 4_000L;
    private static final long LIVE_VIDEO_STALL_RESTART_MS = 5_000L;
    private static final long LIVE_RESTART_COOLDOWN_MS = 6_000L;

    private volatile boolean displayFrozen = false;
    private volatile long displayFrozenPosMs = 0;
    private volatile long displayStartPosMs = 0;
    private volatile long displayWallStartNs = 0;
    private volatile long lastHardResyncAtMs = 0;

    private volatile long lastVideoFrameAtMs = 0L;
    private volatile long playbackStartedAtMs = 0L;
    private volatile long lastLiveRestartAtMs = 0L;

    // ==================== Position tracking ====================

    long currentVideoPosMs(ScreenState state, long serverNowMs, boolean liveStream, long durationMs) {
        long base = Math.max(0L, state.basePosMs());
        if (liveStream) return 0L;
        if (serverNowMs <= 0 || state.startEpochMs() <= 0) return base;
        long pos = base + Math.max(0L, serverNowMs - state.startEpochMs());
        return clampToDuration(pos, durationMs);
    }

    long currentPosMsForDisplay(ScreenState state, long serverNowMs, boolean liveStream, long durationMs,
                                boolean downloading, boolean started, boolean ended,
                                FrameBuffer frameBuffer) {
        if (downloading) {
            return currentVideoPosMs(state, serverNowMs, liveStream, durationMs);
        }
        if (started && !ended && displayWallStartNs <= 0) {
            return currentVideoPosMs(state, serverNowMs, liveStream, durationMs);
        }
        if (displayFrozen) {
            return clampToDuration(Math.max(0L, displayFrozenPosMs), durationMs);
        }
        long ws = displayWallStartNs;
        if (ws > 0) {
            long elapsedMs = Math.max(0L, (System.nanoTime() - ws) / 1_000_000L);
            return clampToDuration(Math.max(0L, displayStartPosMs + elapsedMs), durationMs);
        }
        return currentVideoPosMs(state, serverNowMs, liveStream, durationMs);
    }

    long clampToDuration(long posMs, long durationMs) {
        if (durationMs > 0) {
            return Math.min(Math.max(0L, posMs), durationMs);
        }
        return Math.max(0L, posMs);
    }

    // ==================== Display freeze / unfreeze ====================

    void freeze(long posMs, long durationMs) {
        displayFrozen = true;
        displayFrozenPosMs = clampToDuration(posMs, durationMs);
    }

    void unfreezeWithClock(long wallStartNs, long frozenPosMs, long downloadStartWallMs, long durationMs) {
        this.displayWallStartNs = wallStartNs;
        this.displayFrozen = false;

        if (downloadStartWallMs > 0) {
            long downloadDurationMs = System.currentTimeMillis() - downloadStartWallMs;
            this.displayStartPosMs = clampToDuration(frozenPosMs, durationMs) + downloadDurationMs;
        } else {
            this.displayStartPosMs = clampToDuration(frozenPosMs, durationMs);
        }
    }

    void clearDisplay() {
        displayFrozen = false;
        displayFrozenPosMs = 0;
        displayStartPosMs = 0;
        displayWallStartNs = 0;
    }

    // ==================== Resync logic ====================

    boolean shouldHardResync(ScreenState state, long serverNowMs, boolean liveStream, boolean started,
                             boolean ended, boolean downloading, boolean displayFrozen,
                             boolean playerRunning, long durationMs) {
        if (liveStream) return false;
        if (!started || ended || downloading || displayFrozen) return false;
        if (!playerRunning) return false;
        if (displayWallStartNs <= 0 || serverNowMs <= 0 || state.startEpochMs() <= 0) return false;

        long now = System.currentTimeMillis();
        if (now - lastHardResyncAtMs < DRIFT_RESYNC_COOLDOWN_MS) return false;

        long serverPosMs = currentVideoPosMs(state, serverNowMs, liveStream, durationMs);
        long localPosMs = currentPosMsForDisplay(state, serverNowMs, liveStream, durationMs, downloading, started, ended, null);
        long driftMs = Math.abs(serverPosMs - localPosMs);
        return driftMs >= DRIFT_RESYNC_THRESHOLD_MS;
    }

    void markHardResync() {
        lastHardResyncAtMs = System.currentTimeMillis();
    }

    void clearResyncCooldown() {
        lastHardResyncAtMs = 0;
    }

    // ==================== Live restart logic ====================

    boolean shouldRestartLiveStream(boolean liveStream, boolean started, boolean downloading,
                                    boolean ended, boolean playerRunning, long nowMs) {
        if (!liveStream || !started || downloading || ended) return false;
        if (!playerRunning) return false;
        if ((nowMs - playbackStartedAtMs) < LIVE_VIDEO_STALL_RESTART_MS) return false;
        if ((nowMs - lastLiveRestartAtMs) < LIVE_RESTART_COOLDOWN_MS) return false;
        if (lastVideoFrameAtMs <= 0L) return true;
        return (nowMs - lastVideoFrameAtMs) >= LIVE_VIDEO_STALL_RESTART_MS;
    }

    void markLiveRestart(long nowMs) {
        lastLiveRestartAtMs = nowMs;
        lastVideoFrameAtMs = 0L;
        playbackStartedAtMs = nowMs;
    }

    // ==================== Frame / playback tracking ====================

    void onVideoFrame() {
        lastVideoFrameAtMs = System.currentTimeMillis();
    }

    void onPlaybackStart(long nowMs) {
        playbackStartedAtMs = nowMs;
        lastVideoFrameAtMs = 0L;
    }

    void reset() {
        displayFrozen = false;
        displayFrozenPosMs = 0;
        displayStartPosMs = 0;
        displayWallStartNs = 0;
        lastHardResyncAtMs = 0;
        lastVideoFrameAtMs = 0L;
        playbackStartedAtMs = 0L;
        lastLiveRestartAtMs = 0L;
    }

    // ==================== Getters / setters ====================

    boolean isDisplayFrozen() { return displayFrozen; }
    long getDisplayFrozenPosMs() { return displayFrozenPosMs; }
    long getDisplayStartPosMs() { return displayStartPosMs; }
    long getDisplayWallStartNs() { return displayWallStartNs; }
    long getLastVideoFrameAtMs() { return lastVideoFrameAtMs; }
    long getPlaybackStartedAtMs() { return playbackStartedAtMs; }

    void setDisplayFrozenPosMs(long posMs) { this.displayFrozenPosMs = posMs; }
    void setDisplayStartPosMs(long posMs) { this.displayStartPosMs = posMs; }
}
