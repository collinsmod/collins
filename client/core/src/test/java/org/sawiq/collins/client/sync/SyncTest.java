package org.sawiq.collins.client.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SyncTest {

    @Test
    void offsetComesFromLowLatencySamples() {
        ClockSync sync = new ClockSync();
        // Server is 1000 ms ahead. Two clean samples and one delayed by queuing on the way back.
        sync.addSample(0, 1_010, 20);
        sync.addSample(100, 1_115, 130);
        sync.addSample(200, 1_210, 900);

        assertEquals(1_000, sync.offsetMs(), 5);
        assertEquals(20, sync.roundTripMs());
    }

    @Test
    void seedIsReplacedByTheFirstRealSample() {
        ClockSync sync = new ClockSync();
        sync.seed(5_000, 1_000);
        assertEquals(4_000, sync.offsetMs());

        sync.addSample(0, 3_010, 20);

        assertEquals(3_000, sync.offsetMs());
        sync.seed(9_999, 0);
        assertEquals(3_000, sync.offsetMs());
    }

    @Test
    void smallDriftIsIgnored() {
        assertInstanceOf(DriftPolicy.None.class, DriftPolicy.decide(10_000, 10_030, 0));
    }

    @Test
    void mediumDriftIsNudgedTowardsTheTarget() {
        DriftPolicy.Correction behind = DriftPolicy.decide(10_000, 10_300, 0);
        DriftPolicy.Correction ahead = DriftPolicy.decide(10_300, 10_000, 0);

        assertTrue(((DriftPolicy.Nudge) behind).rate() > 1);
        assertTrue(((DriftPolicy.Nudge) ahead).rate() < 1);
        assertTrue(((DriftPolicy.Nudge) behind).rate() <= 1 + DriftPolicy.MAX_RATE_NUDGE);
    }

    @Test
    void largeDriftSeeksButRespectsCooldown() {
        assertEquals(new DriftPolicy.Seek(20_000), DriftPolicy.decide(10_000, 20_000, 10_000));
        assertInstanceOf(DriftPolicy.None.class, DriftPolicy.decide(10_000, 20_000, 500));
    }

    @Test
    void aRunningCorrectionContinuesUntilSettled() {
        assertInstanceOf(DriftPolicy.Nudge.class, DriftPolicy.decide(10_000, 10_030, 0, true));
        assertInstanceOf(DriftPolicy.None.class, DriftPolicy.decide(10_000, 10_010, 0, true));
    }

    @Test
    void smallNudgesStayBelowAnAudibleRate() {
        var nudge = (DriftPolicy.Nudge) DriftPolicy.decide(10_000, 10_060, 0);
        assertTrue(nudge.rate() > 1 && nudge.rate() < 1.005);
    }
}
