package org.sawiq.collins.mc.audio;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/**
 * How much of a screen's sound the world swallows on its way to the listener: the share of solid blocks on the
 * straight line between them, counted in quarter-block steps and saturating after a wall about three blocks thick.
 */
public final class Occlusion {

    private static final double STEP = 0.25;
    private static final double FULL_BLOCKS = 3;

    private Occlusion() {
    }

    /** 0 for a clear line, 1 for heavily blocked. Client thread. */
    public static double between(Level level, double[] from, double[] to) {
        double dx = to[0] - from[0];
        double dy = to[1] - from[1];
        double dz = to[2] - from[2];
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        // The screen sits on its own blocks; stop just short of them.
        int steps = (int) Math.max(0, (length - 0.6) / STEP);
        int solid = 0;
        BlockPos last = null;
        for (int i = 1; i <= steps; i++) {
            double t = i * STEP / length;
            BlockPos pos = BlockPos.containing(from[0] + dx * t, from[1] + dy * t, from[2] + dz * t);
            if (pos.equals(last)) {
                continue;
            }
            last = pos;
            if (level.getBlockState(pos).canOcclude()) {
                solid++;
            }
        }
        return Math.min(1, solid / FULL_BLOCKS);
    }
}
