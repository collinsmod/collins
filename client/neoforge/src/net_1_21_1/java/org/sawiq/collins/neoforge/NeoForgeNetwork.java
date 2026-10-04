package org.sawiq.collins.neoforge;

import java.util.function.Consumer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.DirectionalPayloadHandler;
import org.sawiq.collins.mc.compat.CollinsPayload;

/**
 * Collins channel registration for NeoForge 1.21.1 - 1.21.6. Both directions share one registration here, so
 * client packets go to a sink the client half installs; dedicated servers keep the no-op default.
 */
final class NeoForgeNetwork {

    private static volatile Consumer<byte[]> clientSink = data -> { };

    private NeoForgeNetwork() {
    }

    /** Optional, so players with Collins can join servers without it and the other way round. */
    static void registerPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playBidirectional(CollinsPayload.TYPE, CollinsPayload.CODEC,
                new DirectionalPayloadHandler<>(
                        (payload, context) -> clientSink.accept(payload.data()),
                        NeoForgeServerSide::onPayload));
    }

    static void setClientSink(Consumer<byte[]> sink) {
        clientSink = sink;
    }
}
