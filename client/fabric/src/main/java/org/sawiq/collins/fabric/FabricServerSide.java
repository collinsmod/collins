package org.sawiq.collins.fabric;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import org.sawiq.collins.mc.compat.CollinsPayload;
import org.sawiq.collins.mc.server.ModServerSide;

/** Server half on Fabric: dedicated servers and the integrated server of single-player worlds. */
final class FabricServerSide {

    private FabricServerSide() {
    }

    static void init() {
        ModServerSide side = new ModServerSide((player, packet) -> {
            if (ServerPlayNetworking.canSend(player, CollinsPayload.TYPE)) {
                ServerPlayNetworking.send(player, new CollinsPayload(packet));
            }
        });
        String version = FabricLoader.getInstance().getModContainer("collins")
                .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("dev");

        ServerLifecycleEvents.SERVER_STARTED.register(server -> side.onServerStarted(server, version));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> side.onServerStopping());
        ServerTickEvents.END_SERVER_TICK.register(server -> side.onTick());
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> side.onJoin(handler.getPlayer()));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> side.onQuit(handler.getPlayer()));
        ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register((player, origin, destination) -> side.onDimensionChanged(player));
        ServerPlayNetworking.registerGlobalReceiver(CollinsPayload.TYPE, (payload, context) -> side.onPacket(context.player(), payload.data()));
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> side.registerCommands(dispatcher));
    }
}
