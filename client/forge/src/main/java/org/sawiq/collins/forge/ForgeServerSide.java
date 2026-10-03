package org.sawiq.collins.forge;

import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import org.sawiq.collins.mc.server.ModServerSide;

/** Server half on Forge: dedicated servers and the integrated server of single-player worlds. */
final class ForgeServerSide {

    private static final ModServerSide SIDE = new ModServerSide(new ModServerSide.Channel() {
        @Override
        public boolean isOpen(ServerPlayer player) {
            return CollinsForge.canSend(player.connection.getConnection());
        }

        @Override
        public void send(ServerPlayer player, byte[] packet) {
            CollinsForge.send(packet, player.connection.getConnection());
        }
    });

    private ForgeServerSide() {
    }

    static void init(String version) {
        ServerStartedEvent.BUS.addListener(event -> SIDE.onServerStarted(event.getServer(), version));
        ServerStoppingEvent.BUS.addListener(event -> SIDE.onServerStopping());
        TickEvent.ServerTickEvent.Post.BUS.addListener(event -> SIDE.onTick());
        PlayerEvent.PlayerLoggedInEvent.BUS.addListener(event -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                SIDE.onJoin(player);
            }
        });
        PlayerEvent.PlayerLoggedOutEvent.BUS.addListener(event -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                SIDE.onQuit(player);
            }
        });
        PlayerEvent.PlayerChangedDimensionEvent.BUS.addListener(event -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                SIDE.onDimensionChanged(player);
            }
        });
        RegisterCommandsEvent.BUS.addListener(event -> SIDE.registerCommands(event.getDispatcher()));
    }

    static void onPacket(ServerPlayer player, byte[] packet) {
        if (player != null) {
            SIDE.onPacket(player, packet);
        }
    }
}
