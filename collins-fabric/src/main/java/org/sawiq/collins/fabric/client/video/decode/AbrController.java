package org.sawiq.collins.fabric.client.video.decode;

import org.sawiq.collins.fabric.client.video.source.HlsVariantPicker;

import java.util.List;

/**
 * Adaptive bitrate controller for HLS streams.
 *
 * <p>Monitors frame-grab latency during playback and decides when to
 * switch to a higher or lower quality variant. The controller is
 * intentionally simple: it tracks a rolling window of grab durations
 * and triggers a switch when the average crosses a threshold for a
 * sustained period.</p>
 *
 * <h2>Algorithm</h2>
 * <ul>
 *   <li>Maintains a ring buffer of the last {@link #WINDOW_SIZE} grab
 *       durations (in microseconds)</li>
 *   <li>Computes the average periodically</li>
 *   <li>If the average exceeds {@link #DOWNSCALE_THRESHOLD_US} for
 *       {@link #SUSTAINED_BUCKETS} consecutive check intervals, signals
 *       a {@link Action#DOWNSCALE}</li>
 *   <li>If the average stays below {@link #UPSCALE_THRESHOLD_US} for
 *       {@link #SUSTAINED_BUCKETS} intervals and we're not already at
 *       the highest variant, signals {@link Action#UPSCALE}</li>
 *   <li>After any switch, enters a {@link #COOLDOWN_MS} cooldown to
 *       avoid oscillation</li>
 * </ul>
 *
 * <h2>Thread safety</h2>
 * All methods are designed to be called from the single decode thread.
 * No synchronization needed.
 */
public final class AbrController {

    /** Ring buffer capacity. ~120 frames at 30fps = 4s of data. */
    private static final int WINDOW_SIZE = 120;

    /** Check the rolling average every N samples. */
    private static final int CHECK_INTERVAL = 30;

    /** Average grab latency above this → consider downscaling (33ms = ~30fps budget). */
    private static final long DOWNSCALE_THRESHOLD_US = 50_000L;

    /** Average grab latency below this → consider upscaling (16ms = ~60fps headroom). */
    private static final long UPSCALE_THRESHOLD_US = 15_000L;

    /** Consecutive check intervals that must agree before triggering a switch. */
    private static final int SUSTAINED_BUCKETS = 2;

    /** Cooldown after a switch before another can be triggered. */
    private static final long COOLDOWN_MS = 15_000L;

    /** Minimum variant count to bother with ABR. */
    private static final int MIN_VARIANTS = 2;

    public enum Action {
        /** Switch to a lower-resolution variant. */
        DOWNSCALE,
        /** Switch to a higher-resolution variant. */
        UPSCALE,
        /** No change needed. */
        NONE
    }

    private final long[] grabUsWindow = new long[WINDOW_SIZE];
    private int windowIdx = 0;
    private int windowCount = 0;

    private int sampleSinceCheck = 0;
    private int sustainedDownscale = 0;
    private int sustainedUpscale = 0;

    private long lastSwitchMs = 0;
    private boolean enabled = true;
    private Action lastAction = Action.NONE;

    /** Ordered list of variant URLs, ascending by height. Set by the caller. */
    private List<HlsVariantPicker.VariantInfo> variants;
    /** Index into {@link #variants} of the currently playing variant. */
    private int currentIndex = 0;

    /**
     * Sets the available variants (ordered by height ascending) and the
     * index of the one currently being played.
     */
    public void setVariants(List<HlsVariantPicker.VariantInfo> variants, int currentIndex) {
        this.variants = variants;
        this.currentIndex = currentIndex;
        this.enabled = variants != null && variants.size() >= MIN_VARIANTS;
        reset();
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled && variants != null && variants.size() >= MIN_VARIANTS;
    }

    /** Returns the last non-NONE action that was returned by recordGrab. */
    public Action lastAction() {
        return lastAction;
    }

    /** Resets the rolling window and sustained counters (e.g. after a switch). */
    public void reset() {
        windowIdx = 0;
        windowCount = 0;
        sampleSinceCheck = 0;
        sustainedDownscale = 0;
        sustainedUpscale = 0;
    }

    /**
     * Records a single frame-grab latency sample.
     *
     * @param grabUs grab duration in microseconds
     * @return the action to take, or {@link Action#NONE}
     */
    public Action recordGrab(long grabUs) {
        if (!isEnabled()) return Action.NONE;

        grabUsWindow[windowIdx] = grabUs;
        windowIdx = (windowIdx + 1) % WINDOW_SIZE;
        if (windowCount < WINDOW_SIZE) windowCount++;

        sampleSinceCheck++;
        if (sampleSinceCheck < CHECK_INTERVAL) return Action.NONE;
        sampleSinceCheck = 0;

        long avgUs = computeAverage();
        long nowMs = System.currentTimeMillis();
        long sinceSwitch = nowMs - lastSwitchMs;

        // In cooldown
        if (sinceSwitch < COOLDOWN_MS) return Action.NONE;

        if (avgUs > DOWNSCALE_THRESHOLD_US) {
            sustainedDownscale++;
            sustainedUpscale = 0;
            if (sustainedDownscale >= SUSTAINED_BUCKETS && currentIndex > 0) {
                lastSwitchMs = nowMs;
                sustainedDownscale = 0;
                lastAction = Action.DOWNSCALE;
                return Action.DOWNSCALE;
            }
        } else if (avgUs < UPSCALE_THRESHOLD_US) {
            sustainedUpscale++;
            sustainedDownscale = 0;
            if (sustainedUpscale >= SUSTAINED_BUCKETS && currentIndex < variants.size() - 1) {
                lastSwitchMs = nowMs;
                sustainedUpscale = 0;
                lastAction = Action.UPSCALE;
                return Action.UPSCALE;
            }
        } else {
            // In the healthy zone — reset both counters
            sustainedDownscale = 0;
            sustainedUpscale = 0;
        }

        return Action.NONE;
    }

    /**
     * Returns the URL for the target variant after a switch action.
     * Returns null if the switch is not possible (at boundary).
     */
    public String variantUrlFor(Action action) {
        if (variants == null || variants.isEmpty()) return null;
        int targetIndex = switch (action) {
            case DOWNSCALE -> currentIndex - 1;
            case UPSCALE -> currentIndex + 1;
            default -> -1;
        };
        if (targetIndex < 0 || targetIndex >= variants.size()) return null;
        return variants.get(targetIndex).url();
    }

    /** Called after a successful switch to update the current index. */
    public void onSwitched(Action action) {
        if (action == Action.DOWNSCALE) currentIndex = Math.max(0, currentIndex - 1);
        else if (action == Action.UPSCALE) currentIndex = Math.min(variants.size() - 1, currentIndex + 1);
        lastAction = Action.NONE;
        reset();
    }

    public int currentIndex() {
        return currentIndex;
    }

    private long computeAverage() {
        if (windowCount == 0) return 0;
        long sum = 0;
        for (int i = 0; i < windowCount; i++) {
            sum += grabUsWindow[i];
        }
        return sum / windowCount;
    }
}
