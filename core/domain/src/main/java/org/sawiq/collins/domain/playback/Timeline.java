package org.sawiq.collins.domain.playback;

/**
 * Server-authoritative playback clock.
 *
 * <p>{@code positionMs} is the media position at server time {@code anchorMs}; while not paused the
 * position advances in real time from that anchor. Clients compute the current position locally, so
 * the server only sends a new timeline when something discontinuous happens.
 *
 * <p>{@code epoch} increments on every discontinuity (seek, stop, new media). Clients use it to tell a
 * deliberate jump from ordinary drift.
 *
 * @param durationMs total media length, or {@code 0} when live or not yet known
 */
public record Timeline(long positionMs, long anchorMs, boolean paused, long durationMs, boolean loop, int epoch) {

    public Timeline {
        if (positionMs < 0) {
            throw new IllegalArgumentException("positionMs must not be negative: " + positionMs);
        }
        if (durationMs < 0) {
            throw new IllegalArgumentException("durationMs must not be negative: " + durationMs);
        }
    }

    /** A paused timeline at the start, used for screens without media. */
    public static Timeline stopped(long nowMs) {
        return new Timeline(0, nowMs, true, 0, false, 0);
    }

    public boolean hasKnownDuration() {
        return durationMs > 0;
    }

    /** Media position at server time {@code nowMs}, wrapped when looping and clamped to the duration otherwise. */
    public long positionAt(long nowMs) {
        if (paused) {
            return positionMs;
        }
        long raw = Math.max(0, positionMs + (nowMs - anchorMs));
        if (!hasKnownDuration()) {
            return raw;
        }
        return loop ? raw % durationMs : Math.min(raw, durationMs);
    }

    /** True once a non-looping timeline with a known duration has played to the end. */
    public boolean isFinishedAt(long nowMs) {
        return !paused && !loop && hasKnownDuration() && positionMs + (nowMs - anchorMs) >= durationMs;
    }

    public Timeline play(long nowMs) {
        if (!paused) {
            return this;
        }
        long start = hasKnownDuration() && positionMs >= durationMs ? 0 : positionMs;
        return new Timeline(start, nowMs, false, durationMs, loop, start == positionMs ? epoch : epoch + 1);
    }

    public Timeline pause(long nowMs) {
        if (paused) {
            return this;
        }
        return new Timeline(positionAt(nowMs), nowMs, true, durationMs, loop, epoch);
    }

    public Timeline seek(long targetMs, long nowMs) {
        long clamped = Math.max(0, hasKnownDuration() ? Math.min(targetMs, durationMs) : targetMs);
        return new Timeline(clamped, nowMs, paused, durationMs, loop, epoch + 1);
    }

    /** Back to the start and paused; used by "stop". */
    public Timeline stop(long nowMs) {
        return new Timeline(0, nowMs, true, durationMs, loop, epoch + 1);
    }

    /** A fresh timeline for new media: unknown duration, from the start, playing unless {@code startPaused}. */
    public Timeline restart(long nowMs, boolean startPaused) {
        return new Timeline(0, nowMs, startPaused, 0, loop, epoch + 1);
    }

    /** Re-anchors first so the position stays continuous when the duration starts clamping or wrapping. */
    public Timeline withDuration(long newDurationMs, long nowMs) {
        long position = positionAt(nowMs);
        return new Timeline(position, nowMs, paused, Math.max(0, newDurationMs), loop, epoch);
    }

    public Timeline withLoop(boolean newLoop, long nowMs) {
        long position = positionAt(nowMs);
        return new Timeline(position, nowMs, paused, durationMs, newLoop, epoch);
    }
}
