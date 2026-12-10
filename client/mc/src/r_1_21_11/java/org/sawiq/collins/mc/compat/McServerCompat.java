package org.sawiq.collins.mc.compat;

import org.sawiq.collins.server.command.CommandArguments;
import com.mojang.authlib.GameProfile;
import java.nio.file.Path;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.level.storage.LevelResource;

/** Server-side lookups that changed between versions (1.21.11 permission sets). */
public final class McServerCompat {

    private McServerCompat() {
    }

    /** Game-master level (command level 2), the default bar for Collins admin actions. */
    public static boolean isOperator(ServerPlayer player) {
        return player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    public static boolean isOperator(CommandSourceStack source) {
        return source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    public static String dimensionId(ServerPlayer player) {
        return player.level().dimension().identifier().toString();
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
        return profile.name();
    }

    /** Argument types for command trees; Brigadier's own are accepted on this version. */
    public static CommandArguments commandArguments() {
        return CommandArguments.BRIGADIER;
    }
}
