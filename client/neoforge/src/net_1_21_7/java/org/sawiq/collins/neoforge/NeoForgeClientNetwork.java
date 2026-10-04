package org.sawiq.collins.neoforge;

import java.util.function.Consumer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import org.sawiq.collins.mc.compat.CollinsPayload;

/** Client side of the Collins channel on NeoForge 1.21.7 and newer. */
final class NeoForgeClientNetwork {

    private NeoForgeClientNetwork() {
    }

    static void registerHandler(IEventBus modBus, Consumer<byte[]> sink) {
        modBus.addListener((RegisterClientPayloadHandlersEvent event) ->
                event.register(CollinsPayload.TYPE, (payload, context) -> sink.accept(payload.data())));
    }

    static void sendToServer(CollinsPayload payload) {
        ClientPacketDistributor.sendToServer(payload);
    }
}
