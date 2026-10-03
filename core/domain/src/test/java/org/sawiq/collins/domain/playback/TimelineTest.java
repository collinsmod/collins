package org.sawiq.collins.domain.playback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TimelineTest {

    @Test
    void positionAdvancesOnlyWhilePlaying() {
        Timeline playing = Timeline.stopped(1_000).play(1_000);

        assertEquals(500, playing.positionAt(1_500));
        assertEquals(500, playing.pause(1_500).positionAt(9_000));
    }

    @Test
    void loopingWrapsAroundKnownDuration() {
        Timeline timeline = Timeline.stopped(0).withLoop(true, 0).withDuration(10_000, 0).play(0);

        assertEquals(2_000, timeline.positionAt(12_000));
        assertFalse(timeline.isFinishedAt(50_000));
    }

    @Test
    void nonLoopingTimelineClampsAndFinishes() {
        Timeline timeline = Timeline.stopped(0).withDuration(10_000, 0).play(0);

        assertEquals(10_000, timeline.positionAt(12_000));
        assertTrue(timeline.isFinishedAt(10_000));
        assertFalse(timeline.isFinishedAt(9_999));
    }

    @Test
    void seekBumpsEpochAndClampsToDuration() {
        Timeline timeline = Timeline.stopped(0).withDuration(10_000, 0);
        Timeline sought = timeline.seek(50_000, 100);

        assertEquals(10_000, sought.positionMs());
        assertEquals(timeline.epoch() + 1, sought.epoch());
        assertEquals(0, timeline.seek(-5, 100).positionMs());
    }

    @Test
    void addingDurationKeepsCurrentPositionContinuous() {
        Timeline timeline = Timeline.stopped(0).play(0);

        Timeline withDuration = timeline.withDuration(60_000, 4_000);

        assertEquals(4_000, withDuration.positionAt(4_000));
        assertEquals(timeline.epoch(), withDuration.epoch());
    }

    @Test
    void playingAFinishedTimelineStartsOver() {
        Timeline ended = Timeline.stopped(0).withDuration(1_000, 0).play(0).pause(5_000);

        Timeline replay = ended.play(6_000);

        assertEquals(0, replay.positionAt(6_000));
        assertEquals(ended.epoch() + 1, replay.epoch());
    }
}
