package org.sawiq.collins.client.sync;

/**
 * Milliseconds since the epoch that never jump. {@code System.currentTimeMillis()} steps when the OS corrects
 * its clock, which would shift every screen at once; this clock reads the wall time once and then only adds
 * monotonic time. The server offset from {@link ClockSync} absorbs the difference to real time.
 */
public final class WallClock {

    private static final long BASE_MS = System.currentTimeMillis();
    private static final long BASE_NANOS = System.nanoTime();

    private WallClock() {
    }

    public static long nowMs() {
        return BASE_MS + (System.nanoTime() - BASE_NANOS) / 1_000_000;
    }
}
