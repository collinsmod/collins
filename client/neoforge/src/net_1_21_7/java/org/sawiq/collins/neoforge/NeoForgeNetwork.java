package org.sawiq.collins.neoforge;

import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.sawiq.collins.mc.compat.CollinsPayload;

/** Collins channel registration for NeoForge 1.21.7 and newer, where client handlers have their own event. */
final class NeoForgeNetwork {

    private NeoForgeNetwork() {
    }

    /**
     * Optional, so players with Collins can join servers without it and the other way round. The client
     * handler is added separately by {@link NeoForgeClientNetwork} so dedicated servers never load client classes.
     */
    static void registerPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional()
                .playBidirectional(CollinsPayload.TYPE, CollinsPayload.CODEC, NeoForgeServerSide::onPayload);
    }
}
