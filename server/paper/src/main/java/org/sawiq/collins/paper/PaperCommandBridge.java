package org.sawiq.collins.paper;

import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.sawiq.collins.domain.access.Actor;
import org.sawiq.collins.domain.access.Permission;
import org.sawiq.collins.domain.screen.BlockPos;
import org.sawiq.collins.server.command.CommandBridge;

/** Connects the shared command tree to Paper's Brigadier sources. */
final class PaperCommandBridge implements CommandBridge<CommandSourceStack> {

    private static final int TARGET_REACH = 8;

    private final Supplier<Optional<String>> reload;

    PaperCommandBridge(Supplier<Optional<String>> reload) {
        this.reload = reload;
    }

    @Override
    public Actor actor(CommandSourceStack source) {
        Player player = player(source);
        if (player != null) {
            return new SenderActor(player.getUniqueId(), player.getName(), player);
        }
        CommandSender sender = source.getSender();
        return new SenderActor(Actor.CONSOLE_ID, sender.getName(), sender);
    }

    @Override
    public String locale(CommandSourceStack source) {
        Player player = player(source);
        if (player != null) {
            Locale locale = player.locale();
            return (locale.getLanguage() + "_" + locale.getCountry()).toLowerCase(Locale.ROOT);
        }
        return Locale.getDefault().getLanguage();
    }

    @Override
    public Optional<Location> location(CommandSourceStack source) {
        if (player(source) == null) {
            return Optional.empty();
        }
        org.bukkit.Location at = source.getLocation();
        return Optional.of(new Location(PaperWorlds.dimensionOf(at.getWorld()), at.getX(), at.getY(), at.getZ()));
    }

    @Override
    public Optional<BlockPos> targetBlock(CommandSourceStack source) {
        Player player = player(source);
        if (player == null) {
            return Optional.empty();
        }
        Block block = player.getTargetBlockExact(TARGET_REACH);
        return block == null ? Optional.empty() : Optional.of(new BlockPos(block.getX(), block.getY(), block.getZ()));
    }

    @Override
    public void reply(CommandSourceStack source, String message, boolean isError) {
        source.getSender().sendMessage(Component.text(message, isError ? NamedTextColor.RED : NamedTextColor.GRAY));
    }

    @Override
    public Optional<String> reload() {
        return reload.get();
    }

    /**
     * The player the command runs as: the executor, so {@code /execute as <player> run collins ...} from the console
     * or a command block acts for that player, the same as on mod servers.
     */
    private static Player player(CommandSourceStack source) {
        return source.getExecutor() instanceof Player player ? player : null;
    }

    /** Command sender as an actor; the console passes every permission check. */
    private record SenderActor(UUID id, String name, CommandSender sender) implements Actor {
        @Override
        public boolean hasPermission(Permission permission) {
            return isConsole() || sender.hasPermission(permission.node());
        }
    }
}
