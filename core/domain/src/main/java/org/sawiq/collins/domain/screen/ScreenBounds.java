package org.sawiq.collins.domain.screen;

import java.util.Objects;

/**
 * Flat block-aligned region a screen occupies, inclusive on both corners, plus the side the picture faces.
 *
 * <p>A screen is one block thick along its facing axis. Width and height are measured in the plane of the
 * picture as a viewer standing in front of it sees them.
 */
public record ScreenBounds(BlockPos min, BlockPos max, Facing facing) {

    public static final int MAX_SIDE_BLOCKS = 64;

    public ScreenBounds {
        Objects.requireNonNull(min, "min");
        Objects.requireNonNull(max, "max");
        Objects.requireNonNull(facing, "facing");
        BlockPos lo = BlockPos.min(min, max);
        BlockPos hi = BlockPos.max(min, max);
        min = lo;
        max = hi;
        int depth = switch (facing) {
            case NORTH, SOUTH -> hi.z() - lo.z();
            case WEST, EAST -> hi.x() - lo.x();
            case UP, DOWN -> hi.y() - lo.y();
        };
        if (depth != 0) {
            throw new IllegalArgumentException("A screen must be one block thick along " + facing);
        }
    }

    /** Builds bounds from two selected corners; the facing must be compatible with the flat axis. */
    public static ScreenBounds of(BlockPos a, BlockPos b, Facing facing) {
        return new ScreenBounds(a, b, facing);
    }

    public int widthBlocks() {
        return switch (facing) {
            case NORTH, SOUTH, UP, DOWN -> max.x() - min.x() + 1;
            case WEST, EAST -> max.z() - min.z() + 1;
        };
    }

    public int heightBlocks() {
        return switch (facing) {
            case NORTH, SOUTH, WEST, EAST -> max.y() - min.y() + 1;
            case UP, DOWN -> max.z() - min.z() + 1;
        };
    }

    public boolean isWithinSizeLimit(int maxSideBlocks) {
        return widthBlocks() <= maxSideBlocks && heightBlocks() <= maxSideBlocks;
    }

    public boolean contains(BlockPos pos) {
        return pos.x() >= min.x() && pos.x() <= max.x()
                && pos.y() >= min.y() && pos.y() <= max.y()
                && pos.z() >= min.z() && pos.z() <= max.z();
    }

    public boolean intersects(ScreenBounds other) {
        return min.x() <= other.max.x() && max.x() >= other.min.x()
                && min.y() <= other.max.y() && max.y() >= other.min.y()
                && min.z() <= other.max.z() && max.z() >= other.min.z();
    }

    public double centerX() {
        return (min.x() + max.x() + 1) / 2.0;
    }

    public double centerY() {
        return (min.y() + max.y() + 1) / 2.0;
    }

    public double centerZ() {
        return (min.z() + max.z() + 1) / 2.0;
    }

    /** Squared distance from a point to the nearest point of the box, zero when inside. */
    public double distanceSquaredTo(double px, double py, double pz) {
        double dx = Math.max(Math.max(min.x() - px, 0), px - (max.x() + 1));
        double dy = Math.max(Math.max(min.y() - py, 0), py - (max.y() + 1));
        double dz = Math.max(Math.max(min.z() - pz, 0), pz - (max.z() + 1));
        return dx * dx + dy * dy + dz * dz;
    }
}
