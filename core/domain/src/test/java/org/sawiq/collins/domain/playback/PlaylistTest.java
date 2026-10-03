package org.sawiq.collins.domain.playback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.sawiq.collins.domain.media.MediaRef;

class PlaylistTest {

    private static final MediaRef A = MediaRef.of("https://example.com/a.mp4");
    private static final MediaRef B = MediaRef.of("https://example.com/b.mp4");
    private static final MediaRef C = MediaRef.of("https://example.com/c.mp4");

    private final Playlist playlist = new Playlist(List.of(A, B, C), 1, false, true);

    @Test
    void removingEntryBeforeCurrentKeepsCurrentMedia() {
        Playlist next = playlist.remove(0);

        assertEquals(B, next.current().orElseThrow());
    }

    @Test
    void removingCurrentEntryDetachesPlaylist() {
        assertTrue(playlist.remove(1).current().isEmpty());
    }

    @Test
    void movingEntriesFollowsCurrentMedia() {
        assertEquals(B, playlist.move(1, 2).current().orElseThrow());
        assertEquals(B, playlist.move(0, 2).current().orElseThrow());
        assertEquals(B, playlist.move(2, 0).current().orElseThrow());
    }

    @Test
    void advanceStopsAtEndUnlessLooping() {
        Playlist atEnd = playlist.jumpTo(2);

        assertTrue(atEnd.advance().isEmpty());
        assertEquals(A, atEnd.withLoop(true).advance().orElseThrow().current().orElseThrow());
    }
}
