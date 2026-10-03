package org.sawiq.collins.domain.access;

/** Who may change a screen besides holders of the admin bypass. Wire ids are explicit and append-only. */
public enum AccessLevel {
    /** Anyone with the matching permission node. */
    EVERYONE(0),
    /** Only the owner (and admins with bypass). */
    OWNER(1);

    private final int wireId;

    AccessLevel(int wireId) {
        this.wireId = wireId;
    }

    public int wireId() {
        return wireId;
    }

    public static AccessLevel fromWireId(int wireId) {
        for (AccessLevel level : values()) {
            if (level.wireId == wireId) {
                return level;
            }
        }
        return OWNER;
    }
}
