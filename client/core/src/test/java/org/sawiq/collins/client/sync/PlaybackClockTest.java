package org.sawiq.collins.client.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PlaybackClockTest {

    private static final long MS = 1_000_000;

    @Test
    void runsOnWallTimeBetweenAudioSteps() {
        PlaybackClock clock = new PlaybackClock();
        clock.reset(0, 0);

        assertEquals(16_000, clock.now(16 * MS));
        assertEquals(33_000, clock.now(33 * MS));
    }

    @Test
    void steppyAudioDoesNotMakeTheClockJump() {
        PlaybackClock clock = new PlaybackClock();
        clock.reset(0, 0);
        long previous = 0;
        // OpenAL reports positions in 20 ms steps while frames are rendered every ~7 ms.
        for (long t = 0; t < 2_000; t += 7) {
            long audible = t / 20 * 20_000;
            clock.follow(audible, t * MS);
            long now = clock.now(t * MS);
            assertTrue(now >= previous, "clock went backwards at " + t + " ms");
            assertTrue(now - previous <= 9_000, "clock jumped at " + t + " ms");
            previous = now;
        }
        assertEquals(2_000_000, previous, 25_000);
    }

    @Test
    void largeDifferenceSnaps() {
        PlaybackClock clock = new PlaybackClock();
        clock.reset(0, 0);

        clock.follow(10_000_000, 100 * MS);

        assertEquals(10_000_000, clock.now(100 * MS));
    }

    @Test
    void pausedClockStandsStill() {
        PlaybackClock clock = new PlaybackClock();
        clock.reset(5_000_000, 0);
        clock.setPaused(true, 100 * MS);

        assertEquals(5_100_000, clock.now(900 * MS));

        clock.setPaused(false, 1_000 * MS);
        assertEquals(5_200_000, clock.now(1_100 * MS));
    }

    @Test
    void rateChangeAppliesFromNowOn() {
        PlaybackClock clock = new PlaybackClock();
        clock.reset(0, 0);
        clock.setRate(1.01, 1_000 * MS);

        assertEquals(2_010_000, clock.now(2_000 * MS));
    }
}
