package org.sawiq.collins.neoforge;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.sawiq.collins.mc.compat.CollinsPayload;

/** Mod entrypoint: registers the Collins channel, the server half and, on clients, the client half. */
@Mod("collins")
public final class CollinsNeoForge {

    public CollinsNeoForge(IEventBus modBus, ModContainer container, Dist dist) {
        String version = container.getModInfo().getVersion().toString();
        modBus.addListener(CollinsNeoForge::registerPayloads);
        NeoForgeServerSide.init(version);
        if (dist.isClient()) {
            NeoForgeClient.init(modBus, version);
        }
    }

    /**
     * Optional, so players with Collins can join servers without it and the other way round. The client
     * handler is added separately by {@link NeoForgeClient} so dedicated servers never load client classes.
     */
    private static void registerPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional()
                .playBidirectional(CollinsPayload.TYPE, CollinsPayload.CODEC, NeoForgeServerSide::onPayload);
    }
}
