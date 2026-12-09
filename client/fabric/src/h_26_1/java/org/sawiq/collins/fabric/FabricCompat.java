package org.sawiq.collins.fabric;

import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.server.level.ServerPlayer;
import net.fabricmc.fabric.api.client.networking.v1.ServerboundPlayChannelEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import org.sawiq.collins.mc.compat.CollinsPayload;

/** Fabric API calls whose names changed between versions (26.1+). */
final class FabricCompat {

    private FabricCompat() {
    }

    static void registerPayloadTypes() {
        PayloadTypeRegistry.serverboundPlay().register(CollinsPayload.TYPE, CollinsPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(CollinsPayload.TYPE, CollinsPayload.CODEC);
    }

    /** Runs {@code action} when the server announces the Collins channel. */
    static void onCollinsChannelRegistered(Runnable action) {
        ServerboundPlayChannelEvents.REGISTER.register((handler, sender, minecraft, channels) -> {
            if (channels.stream().anyMatch(CollinsPayload::isCollinsChannel)) {
                action.run();
            }
        });
    }

    static void onPlayerChangedDimension(Consumer<ServerPlayer> action) {
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> action.accept(player));
    }

    static void registerKey(KeyMapping key) {
        KeyMappingHelper.registerKeyMapping(key);
    }
}
