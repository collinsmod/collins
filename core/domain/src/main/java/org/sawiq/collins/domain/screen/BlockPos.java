package org.sawiq.collins.domain.screen;

/** Integer block coordinates; independent of any Minecraft class so the domain stays platform-free. */
public record BlockPos(int x, int y, int z) {

    public static BlockPos min(BlockPos a, BlockPos b) {
        return new BlockPos(Math.min(a.x, b.x), Math.min(a.y, b.y), Math.min(a.z, b.z));
    }

    public static BlockPos max(BlockPos a, BlockPos b) {
        return new BlockPos(Math.max(a.x, b.x), Math.max(a.y, b.y), Math.max(a.z, b.z));
    }

    public double distanceSquaredTo(double px, double py, double pz) {
        double dx = x + 0.5 - px;
        double dy = y + 0.5 - py;
        double dz = z + 0.5 - pz;
        return dx * dx + dy * dy + dz * dz;
    }
}
