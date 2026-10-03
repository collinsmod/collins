package org.sawiq.collins.fabric;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import org.sawiq.collins.mc.compat.CollinsPayload;
import org.sawiq.collins.protocol.ProtocolVersion;

/** Common entrypoint: registers the Collins payload in both directions. */
public final class CollinsFabric implements ModInitializer {

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.playC2S().register(CollinsPayload.TYPE, CollinsPayload.CODEC);
        PayloadTypeRegistry.playS2C().registerLarge(CollinsPayload.TYPE, CollinsPayload.CODEC, ProtocolVersion.MAX_CLIENTBOUND_BYTES);
        FabricServerSide.init();
    }
}
