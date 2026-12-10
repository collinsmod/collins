package org.sawiq.collins.mc.compat;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import java.util.function.Predicate;
import net.minecraft.commands.suggestions.ServerOnlyCustomSuggestion;
import net.minecraft.server.permissions.PermissionProviderCheck;
import net.minecraft.commands.arguments.BooleanArgument;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.LongArgument;
import net.minecraft.commands.arguments.StringArgument;
import org.sawiq.collins.server.command.CommandArguments;
import com.mojang.authlib.GameProfile;
import java.nio.file.Path;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.level.storage.LevelResource;

/** Server-side lookups that changed between versions (26.1+ permission sets). */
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

    /** Argument types for command trees: 26.4 only accepts the game's serializable wrappers. */
    public static CommandArguments commandArguments() {
        return ARGUMENTS;
    }

    private static final CommandArguments ARGUMENTS = new CommandArguments() {
        @Override
        public ArgumentType<String> word() {
            return StringArgument.word();
        }

        @Override
        public ArgumentType<String> string() {
            return StringArgument.string();
        }

        @Override
        public ArgumentType<String> greedyString() {
            return StringArgument.greedyString();
        }

        @Override
        public ArgumentType<Integer> integer(int min, int max) {
            return IntegerArgument.integer(min, max);
        }

        @Override
        public ArgumentType<Long> longArg(long min) {
            return LongArgument.longArg(min);
        }

        @Override
        public ArgumentType<Boolean> bool() {
            return BooleanArgument.bool();
        }

        @Override
        @SuppressWarnings("unchecked")
        public <S> Predicate<S> requirement(Predicate<S> check) {
            // Only serializable permission checks may sit on nodes; the commands check again when they run.
            return (Predicate<S>) (Predicate<?>) PermissionProviderCheck.ALWAYS_PASS;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <S> SuggestionProvider<S> suggestions(SuggestionProvider<S> provider) {
            ServerOnlyCustomSuggestion wrapped = (server, context, builder) ->
                    provider.getSuggestions((CommandContext<S>) context, builder);
            return wrapped.toBrigadier();
        }
    };
}
