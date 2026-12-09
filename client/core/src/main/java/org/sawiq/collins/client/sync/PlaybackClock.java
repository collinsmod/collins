package org.sawiq.collins.client.sync;

/**
 * Smooth media time for picking video frames.
 *
 * <p>The audio position reported by OpenAL advances in steps of the mixer period (10-20 ms), so frames chosen
 * straight from it are shown for uneven durations and motion judders. This clock runs on the local monotonic
 * time and only leans towards the audio position: small differences are slewed away over a few hundred
 * milliseconds, large ones (a seek, a stall) snap. Without an audio reference it is a plain wall clock.
 *
 * <p>Not thread-safe; owned by the thread that renders the screen.
 */
public final class PlaybackClock {

    /** Differences beyond this are not jitter but a jump, and the clock snaps to the reference. */
    static final long SNAP_US = 120_000;
    /** Share of the remaining difference removed per reference sample. */
    private static final double SLEW = 0.08;

    private long baseMediaUs;
    private long baseNanos;
    private double rate = 1.0;
    private boolean paused;
    private boolean started;

    /** Restarts at {@code mediaUs}, for example after opening or seeking. */
    public void reset(long mediaUs, long nowNanos) {
        baseMediaUs = mediaUs;
        baseNanos = nowNanos;
        started = true;
    }

    /** Freezes or resumes the clock where it is. */
    public void setPaused(boolean pause, long nowNanos) {
        if (pause == paused) {
            return;
        }
        rebase(nowNanos);
        paused = pause;
    }

    /** Playback speed relative to real time; follows the audio pitch used for drift correction. */
    public void setRate(double newRate, long nowNanos) {
        if (newRate != rate) {
            rebase(nowNanos);
            rate = newRate;
        }
    }

    /**
     * Pulls the clock towards what is audible right now.
     *
     * @param referenceUs media time of the sample playing at {@code nowNanos}
     */
    public void follow(long referenceUs, long nowNanos) {
        if (!started) {
            reset(referenceUs, nowNanos);
            return;
        }
        long current = now(nowNanos);
        long error = referenceUs - current;
        if (Math.abs(error) > SNAP_US) {
            reset(referenceUs, nowNanos);
            return;
        }
        rebase(nowNanos);
        baseMediaUs += Math.round(error * SLEW);
    }

    public long now(long nowNanos) {
        if (paused || !started) {
            return baseMediaUs;
        }
        return baseMediaUs + Math.round((nowNanos - baseNanos) / 1000.0 * rate);
    }

    public boolean isStarted() {
        return started;
    }

    private void rebase(long nowNanos) {
        baseMediaUs = now(nowNanos);
        baseNanos = nowNanos;
    }
}
