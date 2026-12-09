package org.sawiq.collins.client.resolve;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PlaybackProblemTest {

    @Test
    void networkFailuresAreUnreachable() {
        assertEquals(PlaybackProblem.UNREACHABLE, PlaybackProblem.classify("YouTube did not answer: Connection reset"));
        assertEquals(PlaybackProblem.UNREACHABLE, PlaybackProblem.classify("io: timed out reading response"));
    }

    @Test
    void refusalsAndMissingVideosAreTold() {
        assertEquals(PlaybackProblem.REFUSED, PlaybackProblem.classify("YouTube refused this video: Sign in to confirm you're not a bot"));
        assertEquals(PlaybackProblem.UNAVAILABLE, PlaybackProblem.classify("This VK video is private, removed or needs a login"));
        assertEquals(PlaybackProblem.OTHER, PlaybackProblem.classify("could not start a decoder thread"));
        // NewPipe's answer for a video id that does not exist; no reason to suggest a proxy.
        assertEquals(PlaybackProblem.OTHER, PlaybackProblem.classify("YouTube refused this video: JSON response is too short"));
    }

    @Test
    void proxyHintOnlyForOftenBlockedPlatforms() {
        assertTrue(PlaybackProblem.UNREACHABLE.proxyMayHelp("youtube"));
        assertFalse(PlaybackProblem.UNREACHABLE.proxyMayHelp("rutube"));
        assertFalse(PlaybackProblem.UNAVAILABLE.proxyMayHelp("youtube"));
    }
}
