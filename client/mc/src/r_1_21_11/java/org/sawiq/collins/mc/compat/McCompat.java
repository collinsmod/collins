package org.sawiq.collins.mc.compat;

import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;

/** Small version-dependent lookups (1.21.11). */
public final class McCompat {

    private McCompat() {
    }

    /** Dimension key as the server names it, for example {@code minecraft:overworld}. */
    public static String dimensionId(Level level) {
        return level.dimension().identifier().toString();
    }

    /** Player's master × jukebox volume, 0–1. */
    public static float mediaVolume() {
        var options = Minecraft.getInstance().options;
        return options.getSoundSourceVolume(SoundSource.MASTER) * options.getSoundSourceVolume(SoundSource.RECORDS);
    }
}
