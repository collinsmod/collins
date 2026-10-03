package org.sawiq.collins.mc;

import java.nio.file.Path;

/** What the shared client code needs from the mod loader (Fabric, NeoForge or Forge). */
public interface LoaderBridge {

    /** Sends one encoded Collins packet to the server on the Collins channel. */
    void sendToServer(byte[] packet);

    /** True when the connected server announced the Collins channel. */
    boolean serverHasCollins();

    String loaderName();

    String modVersion();

    String minecraftVersion();

    Path configDirectory();

    Path gameDirectory();
}
