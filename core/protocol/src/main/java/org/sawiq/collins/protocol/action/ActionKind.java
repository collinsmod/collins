package org.sawiq.collins.protocol.action;

import java.util.EnumSet;
import java.util.Set;

/**
 * Kinds of editor actions. The wire id doubles as a bit position in the "allowed actions" mask the server
 * sends with an editor, so ids must stay below 64 and are never reused.
 */
public enum ActionKind {
    SET_MEDIA(0),
    PLAY(1),
    PAUSE(2),
    STOP(3),
    SEEK(4),
    SET_LOOP(5),
    SET_MODE(6),
    SET_ACCESS(7),
    SET_SETTINGS(8),
    RENAME(9),
    PLAYLIST_ADD(10),
    PLAYLIST_REMOVE(11),
    PLAYLIST_MOVE(12),
    PLAYLIST_JUMP(13),
    PLAYLIST_CLEAR(14),
    PLAYLIST_OPTIONS(15),
    DELETE(16);

    private final int wireId;

    ActionKind(int wireId) {
        this.wireId = wireId;
    }

    public int wireId() {
        return wireId;
    }

    public static ActionKind fromWireId(int wireId) {
        for (ActionKind kind : values()) {
            if (kind.wireId == wireId) {
                return kind;
            }
        }
        return null;
    }

    public static long toMask(Set<ActionKind> kinds) {
        long mask = 0;
        for (ActionKind kind : kinds) {
            mask |= 1L << kind.wireId;
        }
        return mask;
    }

    /** Unknown bits from a newer server are ignored. */
    public static Set<ActionKind> fromMask(long mask) {
        Set<ActionKind> kinds = EnumSet.noneOf(ActionKind.class);
        for (ActionKind kind : values()) {
            if ((mask & (1L << kind.wireId)) != 0) {
                kinds.add(kind);
            }
        }
        return kinds;
    }
}
