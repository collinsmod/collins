package org.sawiq.collins.fabric;

import net.fabricmc.api.ModInitializer;

/** Common entrypoint: registers the Collins payload in both directions. */
public final class CollinsFabric implements ModInitializer {

    @Override
    public void onInitialize() {
        FabricCompat.registerPayloadTypes();
        FabricServerSide.init();
    }
}
