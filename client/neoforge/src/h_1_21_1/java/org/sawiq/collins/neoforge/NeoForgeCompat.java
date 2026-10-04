package org.sawiq.collins.neoforge;

import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.neoforged.neoforge.network.payload.MinecraftRegisterPayload;
import org.sawiq.collins.mc.compat.CollinsPayload;

/** NeoForge calls that differ between versions (1.21.1 - 1.21.5). */
final class NeoForgeCompat {

    private NeoForgeCompat() {
    }

    /**
     * NeoForge up to 1.21.8 tells non-NeoForge servers about its play channels only when the server asks through
     * {@code c:register}. Paper never asks and would then drop every Collins packet to this player, so the channel
     * is announced explicitly with the classic {@code minecraft:register}.
     */
    static void announceChannel() {
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        if (connection != null && !connection.getConnectionType().isNeoForge()) {
            connection.send(new MinecraftRegisterPayload(Set.of(CollinsPayload.TYPE.id())));
        }
    }
}
