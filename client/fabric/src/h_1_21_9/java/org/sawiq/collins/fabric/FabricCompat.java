package org.sawiq.collins.fabric;

import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.server.level.ServerPlayer;
import net.fabricmc.fabric.api.client.networking.v1.C2SPlayChannelEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents;
import org.sawiq.collins.mc.compat.CollinsPayload;

/** Fabric API calls whose names changed between versions (1.21.9 - 1.21.11). */
final class FabricCompat {

    private FabricCompat() {
    }

    static void registerPayloadTypes() {
        PayloadTypeRegistry.playC2S().register(CollinsPayload.TYPE, CollinsPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(CollinsPayload.TYPE, CollinsPayload.CODEC);
    }

    /** Runs {@code action} when the server announces the Collins channel. */
    static void onCollinsChannelRegistered(Runnable action) {
        C2SPlayChannelEvents.REGISTER.register((handler, sender, minecraft, channels) -> {
            if (channels.stream().anyMatch(CollinsPayload::isCollinsChannel)) {
                action.run();
            }
        });
    }

    static void onPlayerChangedDimension(Consumer<ServerPlayer> action) {
        ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register((player, origin, destination) -> action.accept(player));
    }

    static void registerKey(KeyMapping key) {
        KeyBindingHelper.registerKeyBinding(key);
    }
}
