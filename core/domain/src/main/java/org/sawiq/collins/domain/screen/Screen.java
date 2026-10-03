package org.sawiq.collins.domain.screen;

import java.util.Objects;
import java.util.UUID;
import org.sawiq.collins.domain.access.AccessLevel;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.playback.PlaybackMode;
import org.sawiq.collins.domain.playback.Playlist;
import org.sawiq.collins.domain.playback.Timeline;

/**
 * Immutable snapshot of one screen.
 *
 * <p>{@code revision} increases with every accepted change. Editors send the revision they saw, so a change
 * based on stale state is rejected instead of silently overwriting someone else's edit.
 *
 * @param dimension Minecraft dimension key, for example {@code minecraft:overworld}
 */
public record Screen(
        ScreenId id,
        long revision,
        String name,
        UUID owner,
        String dimension,
        ScreenBounds bounds,
        PlaybackMode mode,
        AccessLevel access,
        MediaRef media,
        Playlist playlist,
        ScreenSettings settings,
        Timeline timeline) {

    public static final int MAX_NAME_LENGTH = 32;
    public static final int MAX_DIMENSION_LENGTH = 128;

    public Screen {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(bounds, "bounds");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(access, "access");
        Objects.requireNonNull(media, "media");
        Objects.requireNonNull(playlist, "playlist");
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(timeline, "timeline");
        if (!isValidName(name)) {
            throw new IllegalArgumentException("Invalid screen name: " + name);
        }
        if (dimension == null || dimension.isEmpty() || dimension.length() > MAX_DIMENSION_LENGTH) {
            throw new IllegalArgumentException("Invalid dimension: " + dimension);
        }
        if (revision < 0) {
            throw new IllegalArgumentException("revision must not be negative");
        }
    }

    /** A new, empty screen at revision 0. */
    public static Screen create(String name, UUID owner, String dimension, ScreenBounds bounds, long nowMs) {
        return new Screen(ScreenId.random(), 0, name, owner, dimension, bounds, PlaybackMode.SYNCED,
                AccessLevel.EVERYONE, MediaRef.NONE, Playlist.EMPTY, ScreenSettings.DEFAULTS, Timeline.stopped(nowMs));
    }

    /** 1–32 printable characters, no leading or trailing spaces. */
    public static boolean isValidName(String name) {
        if (name == null || name.isEmpty() || name.length() > MAX_NAME_LENGTH || !name.equals(name.strip())) {
            return false;
        }
        return name.codePoints().noneMatch(c -> Character.isISOControl(c) || c == '§');
    }

    public Screen nextRevision() {
        return new Screen(id, revision + 1, name, owner, dimension, bounds, mode, access, media, playlist, settings, timeline);
    }

    public Screen withName(String newName) {
        return new Screen(id, revision, newName, owner, dimension, bounds, mode, access, media, playlist, settings, timeline);
    }

    public Screen withMode(PlaybackMode newMode) {
        return new Screen(id, revision, name, owner, dimension, bounds, newMode, access, media, playlist, settings, timeline);
    }

    public Screen withAccess(AccessLevel newAccess) {
        return new Screen(id, revision, name, owner, dimension, bounds, mode, newAccess, media, playlist, settings, timeline);
    }

    public Screen withMedia(MediaRef newMedia) {
        return new Screen(id, revision, name, owner, dimension, bounds, mode, access, newMedia, playlist, settings, timeline);
    }

    public Screen withPlaylist(Playlist newPlaylist) {
        return new Screen(id, revision, name, owner, dimension, bounds, mode, access, media, newPlaylist, settings, timeline);
    }

    public Screen withSettings(ScreenSettings newSettings) {
        return new Screen(id, revision, name, owner, dimension, bounds, mode, access, media, playlist, newSettings, timeline);
    }

    public Screen withTimeline(Timeline newTimeline) {
        return new Screen(id, revision, name, owner, dimension, bounds, mode, access, media, playlist, settings, newTimeline);
    }
}
