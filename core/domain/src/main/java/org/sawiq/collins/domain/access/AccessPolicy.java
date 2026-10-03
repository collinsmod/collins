package org.sawiq.collins.domain.access;

import org.sawiq.collins.domain.playback.PlaybackMode;
import org.sawiq.collins.domain.screen.Screen;

/**
 * Decides whether an actor may perform a kind of change on a screen.
 *
 * <p>Two gates apply: the permission node for the kind of change, and the screen's own access level. Holders
 * of {@link Permission#ADMIN_BYPASS} pass the second gate on every screen.
 */
public final class AccessPolicy {

    private AccessPolicy() {
    }

    public static boolean canControl(Actor actor, Screen screen) {
        return actor.hasPermission(Permission.SCREEN_CONTROL) && passesScreenLock(actor, screen);
    }

    public static boolean canEdit(Actor actor, Screen screen) {
        return actor.hasPermission(Permission.SCREEN_EDIT) && passesScreenLock(actor, screen);
    }

    public static boolean canManagePlaylist(Actor actor, Screen screen) {
        return actor.hasPermission(Permission.PLAYLIST_MANAGE) && passesScreenLock(actor, screen);
    }

    public static boolean canDelete(Actor actor, Screen screen) {
        return actor.hasPermission(Permission.SCREEN_DELETE) && (isOwner(actor, screen) || hasBypass(actor));
    }

    /** Changing the access level itself is reserved to the owner and admins. */
    public static boolean canChangeAccess(Actor actor, Screen screen) {
        return actor.hasPermission(Permission.SCREEN_EDIT) && (isOwner(actor, screen) || hasBypass(actor));
    }

    public static boolean canSetMode(Actor actor, Screen screen, PlaybackMode mode) {
        if (!canEdit(actor, screen)) {
            return false;
        }
        boolean touchesBroadcast = mode == PlaybackMode.BROADCAST || screen.mode() == PlaybackMode.BROADCAST;
        return !touchesBroadcast || actor.hasPermission(Permission.SCREEN_MODE_BROADCAST);
    }

    private static boolean passesScreenLock(Actor actor, Screen screen) {
        if (hasBypass(actor)) {
            return true;
        }
        if (screen.mode() == PlaybackMode.BROADCAST && !actor.hasPermission(Permission.SCREEN_MODE_BROADCAST)) {
            return false;
        }
        return screen.access() == AccessLevel.EVERYONE || isOwner(actor, screen);
    }

    private static boolean isOwner(Actor actor, Screen screen) {
        return screen.owner().equals(actor.id());
    }

    private static boolean hasBypass(Actor actor) {
        return actor.isConsole() || actor.hasPermission(Permission.ADMIN_BYPASS);
    }
}
