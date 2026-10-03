package org.sawiq.collins.mc.compat;

import com.mojang.authlib.GameProfile;
import java.nio.file.Path;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

/** Server-side lookups that changed between versions (1.21.5 - 1.21.8: numeric permission levels). */
public final class McServerCompat {

    private McServerCompat() {
    }

    /** Game-master level (command level 2), the default bar for Collins admin actions. */
    public static boolean isOperator(ServerPlayer player) {
        return player.hasPermissions(2);
    }

    public static boolean isOperator(CommandSourceStack source) {
        return source.hasPermission(2);
    }

    public static String dimensionId(ServerLevel level) {
        return level.dimension().location().toString();
    }

    public static String language(ServerPlayer player) {
        return player.clientInformation().language();
    }

    /** Per-world data folder, so single-player worlds keep their own screens. */
    public static Path worldDataDirectory(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("collins");
    }

    /** A player's name from their game profile. */
    public static String profileName(GameProfile profile) {
        return profile.getName();
    }
}
