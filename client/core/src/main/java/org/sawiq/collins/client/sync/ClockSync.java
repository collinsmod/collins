package org.sawiq.collins.client.sync;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;

/**
 * Estimates the offset between this client's clock and the server's from ping/pong samples.
 *
 * <p>Each sample gives {@code offset = serverTime - (send + receive) / 2}, which is exact when the path is
 * symmetric. Samples with the lowest round trip are the least distorted by queuing, so the estimate is the
 * median offset of the best third of recent samples. Until the first sample arrives the offset is 0, which is
 * fine for servers whose clocks are NTP-synchronized anyway.
 */
public final class ClockSync {

    private static final int MAX_SAMPLES = 16;

    private record Sample(long offsetMs, long roundTripMs) {
    }

    private final Deque<Sample> samples = new ArrayDeque<>();
    private volatile long offsetMs;
    private volatile long roundTripMs = -1;

    /**
     * @param clientSendMs    local time the ping was sent
     * @param serverTimeMs    server time in the pong
     * @param clientReceiveMs local time the pong arrived
     */
    public synchronized void addSample(long clientSendMs, long serverTimeMs, long clientReceiveMs) {
        long roundTrip = clientReceiveMs - clientSendMs;
        if (roundTrip < 0 || roundTrip > 10_000) {
            return;
        }
        samples.addLast(new Sample(serverTimeMs - (clientSendMs + clientReceiveMs) / 2, roundTrip));
        while (samples.size() > MAX_SAMPLES) {
            samples.removeFirst();
        }
        List<Sample> best = new ArrayList<>(samples);
        best.sort(Comparator.comparingLong(Sample::roundTripMs));
        best = best.subList(0, Math.max(1, best.size() / 3));
        best.sort(Comparator.comparingLong(Sample::offsetMs));
        Sample median = best.get(best.size() / 2);
        offsetMs = median.offsetMs();
        roundTripMs = best.getFirst().roundTripMs();
    }

    /**
     * Rough first estimate from a single server timestamp (one-way latency is not known). Ignored once real
     * ping samples exist, and never stored as a sample so it cannot outrank them.
     */
    public synchronized void seed(long serverTimeMs, long localMs) {
        if (samples.isEmpty()) {
            offsetMs = serverTimeMs - localMs;
        }
    }

    /** Server time corresponding to local time {@code localMs}. */
    public long serverTime(long localMs) {
        return localMs + offsetMs;
    }

    public long offsetMs() {
        return offsetMs;
    }

    /** Best observed round trip, or -1 before the first sample. */
    public long roundTripMs() {
        return roundTripMs;
    }

    public synchronized void reset() {
        samples.clear();
        offsetMs = 0;
        roundTripMs = -1;
    }
}
