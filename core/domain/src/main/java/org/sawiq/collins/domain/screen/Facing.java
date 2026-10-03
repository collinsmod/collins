package org.sawiq.collins.domain.screen;

/**
 * Direction the picture faces, i.e. where viewers stand. Wire ids are explicit and append-only.
 */
public enum Facing {
    NORTH(0, 0, 0, -1),
    SOUTH(1, 0, 0, 1),
    WEST(2, -1, 0, 0),
    EAST(3, 1, 0, 0),
    UP(4, 0, 1, 0),
    DOWN(5, 0, -1, 0);

    private final int wireId;
    private final int stepX;
    private final int stepY;
    private final int stepZ;

    Facing(int wireId, int stepX, int stepY, int stepZ) {
        this.wireId = wireId;
        this.stepX = stepX;
        this.stepY = stepY;
        this.stepZ = stepZ;
    }

    public int wireId() {
        return wireId;
    }

    public int stepX() {
        return stepX;
    }

    public int stepY() {
        return stepY;
    }

    public int stepZ() {
        return stepZ;
    }

    public boolean isHorizontal() {
        return stepY == 0;
    }

    public static Facing fromWireId(int wireId) {
        for (Facing facing : values()) {
            if (facing.wireId == wireId) {
                return facing;
            }
        }
        throw new IllegalArgumentException("Unknown facing id " + wireId);
    }
}
