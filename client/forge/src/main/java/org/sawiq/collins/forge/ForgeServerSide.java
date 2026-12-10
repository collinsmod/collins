package org.sawiq.collins.forge;

import net.minecraft.server.level.ServerPlayer;
import org.sawiq.collins.mc.server.ModServerSide;

/** Server half on Forge: dedicated servers and the integrated server of single-player worlds. */
final class ForgeServerSide {

    private static final ModServerSide SIDE = new ModServerSide(new ModServerSide.Channel() {
        @Override
        public boolean isOpen(ServerPlayer player) {
            return CollinsForge.canSend(player.connection.getConnection());
        }

        @Override
        public void send(ServerPlayer player, byte[] packet) {
            CollinsForge.send(packet, player.connection.getConnection());
        }
    });

    private ForgeServerSide() {
    }

    static void init(String version) {
        ForgeServerEvents.register(SIDE, version);
    }

    static boolean admit(ServerPlayer player) {
        return player != null && SIDE.admit(player);
    }

    static void onPacket(ServerPlayer player, byte[] packet) {
        if (player != null) {
            SIDE.onAdmittedPacket(player, packet);
        }
    }
}
