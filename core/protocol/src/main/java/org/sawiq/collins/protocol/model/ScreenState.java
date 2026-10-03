package org.sawiq.collins.protocol.model;

import java.util.Objects;
import java.util.UUID;
import org.sawiq.collins.domain.access.AccessLevel;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.playback.PlaybackMode;
import org.sawiq.collins.domain.playback.Timeline;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.domain.screen.ScreenBounds;
import org.sawiq.collins.domain.screen.ScreenId;
import org.sawiq.collins.domain.screen.ScreenSettings;

/**
 * What every nearby client needs to render and play a screen.
 *
 * <p>The full playlist is left out on purpose: viewers only need the current media. Editors receive the
 * playlist separately when they open a screen, which keeps snapshots small even with long playlists.
 */
public record ScreenState(
        ScreenId id,
        long revision,
        String name,
        UUID owner,
        String dimension,
        ScreenBounds bounds,
        PlaybackMode mode,
        AccessLevel access,
        MediaRef media,
        ScreenSettings settings,
        Timeline timeline,
        PlaylistInfo playlist) {

    /** Playlist position without the entries themselves. */
    public record PlaylistInfo(int size, int currentIndex, boolean loop, boolean autoAdvance) {
        public static final PlaylistInfo EMPTY = new PlaylistInfo(0, -1, false, true);
    }

    public ScreenState {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(media, "media");
        Objects.requireNonNull(timeline, "timeline");
    }

    public static ScreenState of(Screen screen) {
        var playlist = screen.playlist();
        return new ScreenState(screen.id(), screen.revision(), screen.name(), screen.owner(), screen.dimension(),
                screen.bounds(), screen.mode(), screen.access(), screen.media(), screen.settings(), screen.timeline(),
                new PlaylistInfo(playlist.entries().size(), playlist.currentIndex(), playlist.loop(), playlist.autoAdvance()));
    }

    public ScreenState withTimeline(long newRevision, Timeline newTimeline, MediaRef newMedia) {
        return new ScreenState(id, newRevision, name, owner, dimension, bounds, mode, access, newMedia, settings,
                newTimeline, playlist);
    }
}
