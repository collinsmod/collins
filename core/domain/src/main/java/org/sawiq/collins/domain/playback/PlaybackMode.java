package org.sawiq.collins.domain.playback;

/**
 * How a screen drives its timeline.
 *
 * <p>Wire ids are explicit and append-only; never derive them from {@link #ordinal()}.
 */
public enum PlaybackMode {
    /** Every viewer plays independently; the server only stores the media. */
    LOCAL(0),
    /** One shared server-authoritative timeline for everyone nearby. */
    SYNCED(1),
    /** Shared timeline that loops forever and is locked against casual edits. */
    BROADCAST(2);

    private final int wireId;

    PlaybackMode(int wireId) {
        this.wireId = wireId;
    }

    public int wireId() {
        return wireId;
    }

    /** Unknown ids from newer peers fall back to {@link #LOCAL}, the mode that needs no coordination. */
    public static PlaybackMode fromWireId(int wireId) {
        for (PlaybackMode mode : values()) {
            if (mode.wireId == wireId) {
                return mode;
            }
        }
        return LOCAL;
    }

    public boolean isShared() {
        return this != LOCAL;
    }
}
