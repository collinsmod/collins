package org.sawiq.collins.neoforge;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.sawiq.collins.mc.compat.CollinsPayload;
import org.sawiq.collins.mc.server.ModServerSide;

/** Server half on NeoForge: dedicated servers and the integrated server of single-player worlds. */
final class NeoForgeServerSide {

    private static final ModServerSide SIDE = new ModServerSide(new ModServerSide.Channel() {
        @Override
        public boolean isOpen(ServerPlayer player) {
            return player.connection.hasChannel(CollinsPayload.TYPE);
        }

        @Override
        public void send(ServerPlayer player, byte[] packet) {
            PacketDistributor.sendToPlayer(player, new CollinsPayload(packet));
        }
    });

    private NeoForgeServerSide() {
    }

    static void init(String version) {
        IEventBus bus = NeoForge.EVENT_BUS;
        bus.addListener((ServerStartedEvent event) -> SIDE.onServerStarted(event.getServer(), version));
        bus.addListener((ServerStoppingEvent event) -> SIDE.onServerStopping());
        bus.addListener((ServerTickEvent.Post event) -> SIDE.onTick());
        bus.addListener((PlayerEvent.PlayerLoggedInEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                SIDE.onJoin(player);
            }
        });
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                SIDE.onQuit(player);
            }
        });
        bus.addListener((PlayerEvent.PlayerChangedDimensionEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                SIDE.onDimensionChanged(player);
            }
        });
        bus.addListener((RegisterCommandsEvent event) -> SIDE.registerCommands(event.getDispatcher()));
    }

    static void onPayload(CollinsPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            SIDE.onPacket(player, payload.data());
        }
    }
}
