package org.sawiq.collins.mc.server;

import com.mojang.brigadier.CommandDispatcher;
import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.sawiq.collins.domain.access.Actor;
import org.sawiq.collins.domain.access.Permission;
import org.sawiq.collins.domain.screen.BlockPos;
import org.sawiq.collins.mc.compat.McServerCompat;
import org.sawiq.collins.server.CollinsServerRuntime;
import org.sawiq.collins.server.command.CollinsCommands;
import org.sawiq.collins.server.command.CommandBridge;
import org.sawiq.collins.server.command.SelectionStore;
import org.sawiq.collins.server.net.PlayerHandle;
import org.sawiq.collins.server.platform.ServerLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Collins on a Minecraft server run by a mod loader: dedicated Fabric/NeoForge/Forge servers and the integrated
 * server of single-player worlds. Loader glue forwards events here; everything runs on the server thread.
 */
public final class ModServerSide {

    private static final Logger LOG = LoggerFactory.getLogger("Collins");
    private static final int TICKS_PER_SECOND = 20;

    private final BiConsumer<ServerPlayer, byte[]> sender;
    private final SelectionStore selections = new SelectionStore();
    private final Map<UUID, ModPlayerHandle> handles = new ConcurrentHashMap<>();
    private volatile CollinsServerRuntime runtime;
    private int ticks;

    /** @param sender sends one Collins packet to a player through the loader's networking */
    public ModServerSide(BiConsumer<ServerPlayer, byte[]> sender) {
        this.sender = sender;
    }

    public void onServerStarted(MinecraftServer server, String modVersion) {
        try {
            runtime = CollinsServerRuntime.start(McServerCompat.worldDataDirectory(server), modVersion, new Slf4jLog());
        } catch (IOException e) {
            LOG.error("Collins could not load its data and stays disabled for this world", e);
        }
    }

    public void onServerStopping() {
        CollinsServerRuntime current = runtime;
        runtime = null;
        handles.clear();
        if (current != null) {
            current.close();
        }
    }

    public void onTick() {
        CollinsServerRuntime current = runtime;
        if (current != null && ++ticks % TICKS_PER_SECOND == 0) {
            current.tick();
        }
    }

    public void onJoin(ServerPlayer player) {
        CollinsServerRuntime current = runtime;
        if (current != null) {
            current.network().onJoin(handleFor(player));
        }
    }

    public void onQuit(ServerPlayer player) {
        handles.remove(player.getUUID());
        selections.clear(player.getUUID());
        CollinsServerRuntime current = runtime;
        if (current != null) {
            current.network().onQuit(player.getUUID());
        }
    }

    public void onDimensionChanged(ServerPlayer player) {
        CollinsServerRuntime current = runtime;
        if (current != null) {
            current.network().onDimensionChanged(handleFor(player));
        }
    }

    public void onPacket(ServerPlayer player, byte[] packet) {
        CollinsServerRuntime current = runtime;
        if (current != null) {
            current.network().onPacket(handleFor(player), packet);
        }
    }

    public void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        CollinsCommands<CommandSourceStack> commands = new CollinsCommands<>(
                () -> runtime == null ? null : runtime.screens(), () -> runtime == null ? null : runtime.network(),
                selections, new Bridge());
        dispatcher.getRoot().addChild(commands.build("collins"));
    }

    private ModPlayerHandle handleFor(ServerPlayer player) {
        ModPlayerHandle handle = handles.get(player.getUUID());
        if (handle == null || handle.player() != player) {
            handle = new ModPlayerHandle(player, sender);
            handles.put(player.getUUID(), handle);
        }
        return handle;
    }

    /** A server player as seen by the shared network code. */
    private record ModPlayerHandle(ServerPlayer player, BiConsumer<ServerPlayer, byte[]> sender) implements PlayerHandle {
        @Override
        public UUID id() {
            return player.getUUID();
        }

        @Override
        public String name() {
            return player.getGameProfile().name();
        }

        @Override
        public boolean hasPermission(Permission permission) {
            return !permission.isOperatorOnlyByDefault() || McServerCompat.isOperator(player);
        }

        @Override
        public String dimension() {
            return McServerCompat.dimensionId(player.level());
        }

        @Override
        public double x() {
            return player.getX();
        }

        @Override
        public double y() {
            return player.getY();
        }

        @Override
        public double z() {
            return player.getZ();
        }

        @Override
        public void send(byte[] packet) {
            sender.accept(player, packet);
        }
    }

    /** Brigadier sources of a vanilla server. */
    private final class Bridge implements CommandBridge<CommandSourceStack> {
        @Override
        public Actor actor(CommandSourceStack source) {
            ServerPlayer player = source.getPlayer();
            if (player != null) {
                return handleFor(player);
            }
            return new ConsoleActor(McServerCompat.isOperator(source));
        }

        @Override
        public String locale(CommandSourceStack source) {
            ServerPlayer player = source.getPlayer();
            return player == null ? "en_us" : McServerCompat.language(player);
        }

        @Override
        public Optional<Location> location(CommandSourceStack source) {
            ServerPlayer player = source.getPlayer();
            if (player == null) {
                return Optional.empty();
            }
            Vec3 at = source.getPosition();
            return Optional.of(new Location(McServerCompat.dimensionId(source.getLevel()), at.x, at.y, at.z));
        }

        @Override
        public Optional<BlockPos> targetBlock(CommandSourceStack source) {
            ServerPlayer player = source.getPlayer();
            if (player == null) {
                return Optional.empty();
            }
            HitResult hit = player.pick(8, 1f, false);
            if (hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK) {
                var pos = block.getBlockPos();
                return Optional.of(new BlockPos(pos.getX(), pos.getY(), pos.getZ()));
            }
            return Optional.empty();
        }

        @Override
        public void reply(CommandSourceStack source, String message, boolean isError) {
            if (isError) {
                source.sendFailure(Component.literal(message));
            } else {
                source.sendSuccess(() -> Component.literal(message), false);
            }
        }

        @Override
        public Optional<String> reload() {
            CollinsServerRuntime current = runtime;
            return current == null ? Optional.of("not running") : current.reloadConfig();
        }
    }

    /** Console, RCON or command blocks: trusted when they carry operator level. */
    private record ConsoleActor(boolean trusted) implements Actor {
        @Override
        public UUID id() {
            return CONSOLE_ID;
        }

        @Override
        public String name() {
            return "Server";
        }

        @Override
        public boolean hasPermission(Permission permission) {
            return trusted;
        }
    }

    private static final class Slf4jLog implements ServerLog {
        @Override
        public void info(String message) {
            LOG.info(message);
        }

        @Override
        public void warn(String message) {
            LOG.warn(message);
        }

        @Override
        public void error(String message, Throwable cause) {
            LOG.error(message, cause);
        }
    }
}
