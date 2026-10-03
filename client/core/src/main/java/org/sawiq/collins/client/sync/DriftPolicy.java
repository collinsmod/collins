package org.sawiq.collins.client.sync;

/**
 * Decides how to react when local playback and the shared timeline disagree.
 *
 * <p>Small drift is invisible and left alone. Medium drift is absorbed by nudging the audio playback rate a
 * little, which listeners do not notice. Large drift, or any drift right after the server reported a seek
 * (a new epoch), means a hard seek.
 */
public final class DriftPolicy {

    /** Drift below this is ignored. */
    public static final long TOLERANCE_MS = 80;
    /** Drift above this is fixed with a seek instead of a rate change. */
    public static final long SEEK_THRESHOLD_MS = 600;
    /**
     * Largest playback-rate adjustment used to catch up (±1.5 %). The rate is applied as OpenAL pitch, and a
     * quarter of a semitone is about where listeners start to notice.
     */
    public static final double MAX_RATE_NUDGE = 0.015;
    /** Minimum time between two corrective seeks, so a slow network does not end in a seek loop. */
    public static final long SEEK_COOLDOWN_MS = 3_000;

    /** What to do now. */
    public sealed interface Correction {
    }

    public record None() implements Correction {
    }

    /** Play slightly faster ({@code > 1}) or slower ({@code < 1}) until back within tolerance. */
    public record Nudge(double rate) implements Correction {
    }

    public record Seek(long targetMs) implements Correction {
    }

    private DriftPolicy() {
    }

    /**
     * @param localMs        where local playback is
     * @param targetMs       where the shared timeline says playback should be
     * @param msSinceLastSeek time since the last corrective seek
     */
    public static Correction decide(long localMs, long targetMs, long msSinceLastSeek) {
        long drift = targetMs - localMs;
        long magnitude = Math.abs(drift);
        if (magnitude <= TOLERANCE_MS) {
            return new None();
        }
        if (magnitude >= SEEK_THRESHOLD_MS) {
            return msSinceLastSeek >= SEEK_COOLDOWN_MS ? new Seek(targetMs) : new None();
        }
        double nudge = Math.min(MAX_RATE_NUDGE, magnitude / 20_000.0);
        return new Nudge(drift > 0 ? 1 + nudge : 1 - nudge);
    }
}
