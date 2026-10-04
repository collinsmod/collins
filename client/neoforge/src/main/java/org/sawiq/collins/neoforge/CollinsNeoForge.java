package org.sawiq.collins.neoforge;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;

/** Mod entrypoint: registers the Collins channel, the server half and, on clients, the client half. */
@Mod("collins")
public final class CollinsNeoForge {

    public CollinsNeoForge(IEventBus modBus, ModContainer container, Dist dist) {
        String version = container.getModInfo().getVersion().toString();
        modBus.addListener(NeoForgeNetwork::registerPayloads);
        NeoForgeServerSide.init(version);
        if (dist.isClient()) {
            NeoForgeClient.init(modBus, version);
        }
    }
}
