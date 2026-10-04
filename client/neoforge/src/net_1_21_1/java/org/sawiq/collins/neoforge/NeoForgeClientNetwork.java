package org.sawiq.collins.neoforge;

import java.util.function.Consumer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.PacketDistributor;
import org.sawiq.collins.mc.compat.CollinsPayload;

/** Client side of the Collins channel on NeoForge 1.21.1 - 1.21.6. */
final class NeoForgeClientNetwork {

    private NeoForgeClientNetwork() {
    }

    static void registerHandler(IEventBus modBus, Consumer<byte[]> sink) {
        NeoForgeNetwork.setClientSink(sink);
    }

    static void sendToServer(CollinsPayload payload) {
        PacketDistributor.sendToServer(payload);
    }
}
