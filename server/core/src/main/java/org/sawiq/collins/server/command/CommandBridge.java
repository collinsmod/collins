package org.sawiq.collins.server.command;

import java.util.Optional;
import org.sawiq.collins.domain.access.Actor;
import org.sawiq.collins.domain.screen.BlockPos;

/**
 * Adapts a platform's command source type to what the shared command tree needs.
 *
 * @param <S> Brigadier source type of the platform ({@code CommandSourceStack} on Paper and on mod servers)
 */
public interface CommandBridge<S> {

    Actor actor(S source);

    /** Minecraft-style locale of the sender, for example {@code ru_ru}; console uses the server default. */
    String locale(S source);

    /** Position of a player sender; empty for the console. */
    Optional<Location> location(S source);

    /** Block the player is looking at within a few blocks, if any. */
    Optional<BlockPos> targetBlock(S source);

    void reply(S source, String message, boolean isError);

    /** Re-reads configuration files; returns a failure message or empty on success. */
    Optional<String> reload();

    /** Argument types the platform's command tree accepts. */
    default CommandArguments arguments() {
        return CommandArguments.BRIGADIER;
    }

    /** A sender's place in the world. */
    record Location(String dimension, double x, double y, double z) {
    }
}
