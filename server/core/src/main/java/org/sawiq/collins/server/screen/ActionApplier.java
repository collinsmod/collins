package org.sawiq.collins.server.screen;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import org.sawiq.collins.domain.access.AccessPolicy;
import org.sawiq.collins.domain.access.Actor;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.media.MediaUrlPolicy;
import org.sawiq.collins.domain.playback.PlaybackMode;
import org.sawiq.collins.domain.playback.Playlist;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.protocol.action.ActionKind;
import org.sawiq.collins.protocol.action.ScreenAction;
import org.sawiq.collins.protocol.packet.ResultCode;
import org.sawiq.collins.server.config.ServerRules;

/**
 * Pure rules for applying one editor action to one screen: permission check, validation and the new state.
 * No locking, storage or networking happens here.
 */
final class ActionApplier {

    /** What a successful action produced and which kind of event viewers need. */
    sealed interface Result {
    }

    record Changed(Screen screen, EventKind event) implements Result {
    }

    record Deleted() implements Result {
    }

    record Failed(ResultCode code, String messageKey) implements Result {
    }

    enum EventKind {
        UPSERT,
        TIMELINE,
        PLAYLIST,
        TIMELINE_AND_PLAYLIST
    }

    private final ServerRules rules;

    ActionApplier(ServerRules rules) {
        this.rules = rules;
    }

    Set<ActionKind> allowedActions(Actor actor, Screen screen) {
        Set<ActionKind> allowed = EnumSet.noneOf(ActionKind.class);
        if (AccessPolicy.canControl(actor, screen)) {
            allowed.addAll(EnumSet.of(ActionKind.SET_MEDIA, ActionKind.PLAY, ActionKind.PAUSE, ActionKind.STOP,
                    ActionKind.SEEK, ActionKind.SET_LOOP));
        }
        if (AccessPolicy.canEdit(actor, screen)) {
            allowed.addAll(EnumSet.of(ActionKind.SET_SETTINGS, ActionKind.RENAME));
            if (AccessPolicy.canSetMode(actor, screen, PlaybackMode.SYNCED)) {
                allowed.add(ActionKind.SET_MODE);
            }
        }
        if (AccessPolicy.canChangeAccess(actor, screen)) {
            allowed.add(ActionKind.SET_ACCESS);
        }
        if (AccessPolicy.canManagePlaylist(actor, screen)) {
            allowed.addAll(EnumSet.of(ActionKind.PLAYLIST_ADD, ActionKind.PLAYLIST_REMOVE, ActionKind.PLAYLIST_MOVE,
                    ActionKind.PLAYLIST_JUMP, ActionKind.PLAYLIST_CLEAR, ActionKind.PLAYLIST_OPTIONS));
        }
        if (AccessPolicy.canDelete(actor, screen)) {
            allowed.add(ActionKind.DELETE);
        }
        return allowed;
    }

    Result apply(Actor actor, Screen screen, ScreenAction action, long nowMs) {
        if (!isPermitted(actor, screen, action)) {
            return new Failed(ResultCode.FORBIDDEN, "collins.error.forbidden");
        }
        return switch (action) {
            case ScreenAction.SetMedia a -> setMedia(screen, a.media(), nowMs);
            case ScreenAction.Play a -> screen.media().isPresent()
                    ? timeline(screen.withTimeline(screen.timeline().play(nowMs)))
                    : new Failed(ResultCode.INVALID, "collins.error.no_media");
            case ScreenAction.Pause a -> timeline(screen.withTimeline(screen.timeline().pause(nowMs)));
            case ScreenAction.Stop a -> timeline(screen.withTimeline(screen.timeline().stop(nowMs)));
            case ScreenAction.Seek a -> timeline(screen.withTimeline(screen.timeline().seek(a.positionMs(), nowMs)));
            case ScreenAction.SetLoop a -> screen.mode() == PlaybackMode.BROADCAST && !a.loop()
                    ? new Failed(ResultCode.INVALID, "collins.error.broadcast_loops")
                    : timeline(screen.withTimeline(screen.timeline().withLoop(a.loop(), nowMs)));
            case ScreenAction.SetMode a -> setMode(screen, a.mode(), nowMs);
            case ScreenAction.SetAccess a -> upsert(screen.withAccess(a.access()));
            case ScreenAction.SetSettings a -> upsert(screen.withSettings(a.settings()));
            case ScreenAction.Rename a -> Screen.isValidName(a.name())
                    ? upsert(screen.withName(a.name()))
                    : new Failed(ResultCode.INVALID, "collins.error.bad_name");
            case ScreenAction.PlaylistAdd a -> playlistAdd(screen, a.media());
            case ScreenAction.PlaylistRemove a -> playlistEdit(screen, a.index(), () -> screen.playlist().remove(a.index()));
            case ScreenAction.PlaylistMove a -> screen.playlist().entries().size() > Math.max(a.from(), a.to())
                    ? playlist(screen.withPlaylist(screen.playlist().move(a.from(), a.to())))
                    : new Failed(ResultCode.INVALID, "collins.error.playlist_index");
            case ScreenAction.PlaylistJump a -> playlistJump(screen, a.index(), nowMs);
            case ScreenAction.PlaylistClear a -> playlist(screen.withPlaylist(screen.playlist().clear()));
            case ScreenAction.PlaylistOptions a -> playlist(screen.withPlaylist(
                    screen.playlist().withLoop(a.loop()).withAutoAdvance(a.autoAdvance())));
            case ScreenAction.Delete a -> new Deleted();
        };
    }

    /** Validates a URL against the protocol policy and the operator's domain allowlist. */
    Optional<Failed> checkMedia(MediaRef media) {
        if (!media.isPresent()) {
            return Optional.empty();
        }
        return switch (rules.urlPolicy().check(media.url())) {
            case MediaUrlPolicy.Rejected r -> Optional.of(new Failed(ResultCode.INVALID,
                    "collins.error.url." + r.reason().name().toLowerCase(java.util.Locale.ROOT)));
            case MediaUrlPolicy.Accepted a -> rules.isHostAllowed(a.host())
                    ? Optional.empty()
                    : Optional.of(new Failed(ResultCode.FORBIDDEN, "collins.error.url.domain_not_allowed"));
        };
    }

    private boolean isPermitted(Actor actor, Screen screen, ScreenAction action) {
        return switch (action.kind()) {
            case SET_MEDIA, PLAY, PAUSE, STOP, SEEK, SET_LOOP -> AccessPolicy.canControl(actor, screen);
            case SET_SETTINGS, RENAME -> AccessPolicy.canEdit(actor, screen);
            case SET_MODE -> AccessPolicy.canSetMode(actor, screen, ((ScreenAction.SetMode) action).mode());
            case SET_ACCESS -> AccessPolicy.canChangeAccess(actor, screen);
            case PLAYLIST_ADD, PLAYLIST_REMOVE, PLAYLIST_MOVE, PLAYLIST_JUMP, PLAYLIST_CLEAR, PLAYLIST_OPTIONS ->
                    AccessPolicy.canManagePlaylist(actor, screen);
            case DELETE -> AccessPolicy.canDelete(actor, screen);
        };
    }

    private Result setMedia(Screen screen, MediaRef media, long nowMs) {
        Optional<Failed> rejected = checkMedia(media);
        if (rejected.isPresent()) {
            return rejected.get();
        }
        Screen changed = screen.withMedia(media)
                .withPlaylist(screen.playlist().detach())
                .withTimeline(media.isPresent() ? screen.timeline().restart(nowMs, false) : screen.timeline().stop(nowMs));
        return new Changed(changed, EventKind.TIMELINE_AND_PLAYLIST);
    }

    private Result setMode(Screen screen, PlaybackMode mode, long nowMs) {
        Screen changed = screen.withMode(mode);
        if (mode == PlaybackMode.BROADCAST) {
            changed = changed.withTimeline(screen.timeline().withLoop(true, nowMs));
        }
        return upsert(changed);
    }

    private Result playlistAdd(Screen screen, MediaRef media) {
        Optional<Failed> rejected = checkMedia(media);
        if (rejected.isPresent()) {
            return rejected.get();
        }
        if (!media.isPresent()) {
            return new Failed(ResultCode.INVALID, "collins.error.no_media");
        }
        if (screen.playlist().isFull()) {
            return new Failed(ResultCode.INVALID, "collins.error.playlist_full");
        }
        return playlist(screen.withPlaylist(screen.playlist().add(media)));
    }

    private Result playlistEdit(Screen screen, int index, java.util.function.Supplier<Playlist> edit) {
        if (index >= screen.playlist().entries().size()) {
            return new Failed(ResultCode.INVALID, "collins.error.playlist_index");
        }
        return playlist(screen.withPlaylist(edit.get()));
    }

    private Result playlistJump(Screen screen, int index, long nowMs) {
        if (index >= screen.playlist().entries().size()) {
            return new Failed(ResultCode.INVALID, "collins.error.playlist_index");
        }
        Playlist playlist = screen.playlist().jumpTo(index);
        MediaRef media = playlist.current().orElseThrow();
        Screen changed = screen.withPlaylist(playlist).withMedia(media).withTimeline(screen.timeline().restart(nowMs, false));
        return new Changed(changed, EventKind.TIMELINE_AND_PLAYLIST);
    }

    private static Result upsert(Screen screen) {
        return new Changed(screen, EventKind.UPSERT);
    }

    private static Result timeline(Screen screen) {
        return new Changed(screen, EventKind.TIMELINE);
    }

    private static Result playlist(Screen screen) {
        return new Changed(screen, EventKind.PLAYLIST);
    }
}
