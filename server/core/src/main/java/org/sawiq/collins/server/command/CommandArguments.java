package org.sawiq.collins.server.command;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import java.util.function.Predicate;

/**
 * Where command trees get their argument types. Brigadier's own work everywhere except Minecraft 26.4+, whose
 * command tree only accepts the game's serializable wrappers; reading values back with Brigadier's getters works
 * for both.
 */
public interface CommandArguments {

    CommandArguments BRIGADIER = new CommandArguments() {
        @Override
        public ArgumentType<String> word() {
            return StringArgumentType.word();
        }

        @Override
        public ArgumentType<String> string() {
            return StringArgumentType.string();
        }

        @Override
        public ArgumentType<String> greedyString() {
            return StringArgumentType.greedyString();
        }

        @Override
        public ArgumentType<Integer> integer(int min, int max) {
            return IntegerArgumentType.integer(min, max);
        }

        @Override
        public ArgumentType<Long> longArg(long min) {
            return LongArgumentType.longArg(min);
        }

        @Override
        public ArgumentType<Boolean> bool() {
            return BoolArgumentType.bool();
        }
    };

    ArgumentType<String> word();

    ArgumentType<String> string();

    ArgumentType<String> greedyString();

    ArgumentType<Integer> integer(int min, int max);

    ArgumentType<Long> longArg(long min);

    ArgumentType<Boolean> bool();

    /**
     * A node requirement in the form the platform accepts. Where only data-driven checks are allowed (26.4) this
     * lets everyone through, so commands must check permissions again when they run.
     */
    default <S> Predicate<S> requirement(Predicate<S> check) {
        return check;
    }

    /** A suggestion provider in the form the platform's command tree accepts. */
    default <S> SuggestionProvider<S> suggestions(SuggestionProvider<S> provider) {
        return provider;
    }
}
