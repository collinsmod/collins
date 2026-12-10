package org.sawiq.collins.client.sync;

/**
 * How far ahead of the shared timeline to seek, so that playback is ready by the time the timeline gets there.
 *
 * <p>Seeking to "now" always lands late: the shared position moves on while the new data loads. Instead the
 * player seeks to {@code now + lead}, holds there, and starts exactly when the timeline arrives. The lead is
 * learned from what happens: time spent waiting after the data was ready shrinks it, a start that still had to
 * wait for data grows it, faster than it shrinks, since being late is the worse mistake.
 *
 * <p>Not thread-safe; used from the client thread.
 */
public final class SeekLead {

    static final long MIN_MS = 200;
    static final long MAX_MS = 8_000;
    /** Kept on top of the learned time, for the network being a little slower than last time. */
    private static final long MARGIN_MS = 120;

    private long leadMs;

    public SeekLead(long initialMs) {
        leadMs = Math.clamp(initialMs, MIN_MS, MAX_MS);
    }

    public long leadMs() {
        return leadMs;
    }

    /** The data was ready {@code idleMs} before the start; part of that wait was not needed. */
    public void readyEarly(long idleMs) {
        long spare = Math.max(0, idleMs - MARGIN_MS);
        leadMs = Math.clamp(leadMs - spare / 2, MIN_MS, MAX_MS);
    }

    /** The start came {@code lateMs} before the data was ready. */
    public void readyLate(long lateMs) {
        leadMs = Math.clamp(leadMs + lateMs + MARGIN_MS, MIN_MS, MAX_MS);
    }
}
