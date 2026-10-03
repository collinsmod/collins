package org.sawiq.collins.protocol.action;

import org.sawiq.collins.domain.access.AccessLevel;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.playback.PlaybackMode;
import org.sawiq.collins.domain.screen.ScreenSettings;

/** One change an editor asks the server to apply to a screen. */
public sealed interface ScreenAction {

    ActionKind kind();

    record SetMedia(MediaRef media) implements ScreenAction {
        public ActionKind kind() {
            return ActionKind.SET_MEDIA;
        }
    }

    record Play() implements ScreenAction {
        public ActionKind kind() {
            return ActionKind.PLAY;
        }
    }

    record Pause() implements ScreenAction {
        public ActionKind kind() {
            return ActionKind.PAUSE;
        }
    }

    record Stop() implements ScreenAction {
        public ActionKind kind() {
            return ActionKind.STOP;
        }
    }

    record Seek(long positionMs) implements ScreenAction {
        public ActionKind kind() {
            return ActionKind.SEEK;
        }
    }

    record SetLoop(boolean loop) implements ScreenAction {
        public ActionKind kind() {
            return ActionKind.SET_LOOP;
        }
    }

    record SetMode(PlaybackMode mode) implements ScreenAction {
        public ActionKind kind() {
            return ActionKind.SET_MODE;
        }
    }

    record SetAccess(AccessLevel access) implements ScreenAction {
        public ActionKind kind() {
            return ActionKind.SET_ACCESS;
        }
    }

    record SetSettings(ScreenSettings settings) implements ScreenAction {
        public ActionKind kind() {
            return ActionKind.SET_SETTINGS;
        }
    }

    record Rename(String name) implements ScreenAction {
        public ActionKind kind() {
            return ActionKind.RENAME;
        }
    }

    record PlaylistAdd(MediaRef media) implements ScreenAction {
        public ActionKind kind() {
            return ActionKind.PLAYLIST_ADD;
        }
    }

    record PlaylistRemove(int index) implements ScreenAction {
        public ActionKind kind() {
            return ActionKind.PLAYLIST_REMOVE;
        }
    }

    record PlaylistMove(int from, int to) implements ScreenAction {
        public ActionKind kind() {
            return ActionKind.PLAYLIST_MOVE;
        }
    }

    record PlaylistJump(int index) implements ScreenAction {
        public ActionKind kind() {
            return ActionKind.PLAYLIST_JUMP;
        }
    }

    record PlaylistClear() implements ScreenAction {
        public ActionKind kind() {
            return ActionKind.PLAYLIST_CLEAR;
        }
    }

    record PlaylistOptions(boolean loop, boolean autoAdvance) implements ScreenAction {
        public ActionKind kind() {
            return ActionKind.PLAYLIST_OPTIONS;
        }
    }

    record Delete() implements ScreenAction {
        public ActionKind kind() {
            return ActionKind.DELETE;
        }
    }
}
