package org.sawiq.collins.domain.screen;

/** How the picture maps onto the screen surface. Wire ids are explicit and append-only. */
public enum FitMode {
    /** Whole picture visible, letterboxed. */
    FIT(0),
    /** Screen fully covered, picture cropped. */
    FILL(1),
    /** Picture stretched to the screen, aspect ratio ignored. */
    STRETCH(2);

    private final int wireId;

    FitMode(int wireId) {
        this.wireId = wireId;
    }

    public int wireId() {
        return wireId;
    }

    public static FitMode fromWireId(int wireId) {
        for (FitMode mode : values()) {
            if (mode.wireId == wireId) {
                return mode;
            }
        }
        return FIT;
    }
}
