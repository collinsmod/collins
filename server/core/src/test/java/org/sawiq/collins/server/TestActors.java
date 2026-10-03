package org.sawiq.collins.server;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.sawiq.collins.domain.access.Permission;
import org.sawiq.collins.domain.screen.BlockPos;
import org.sawiq.collins.domain.screen.Facing;
import org.sawiq.collins.domain.screen.ScreenBounds;
import org.sawiq.collins.protocol.packet.Packet;
import org.sawiq.collins.protocol.packet.PacketCodec;
import org.sawiq.collins.server.net.PlayerHandle;
import org.sawiq.collins.server.platform.ServerLog;

/** Test doubles shared by server-core tests. */
public final class TestActors {

    public static final String OVERWORLD = "minecraft:overworld";
    public static final ScreenBounds WALL = ScreenBounds.of(new BlockPos(0, 64, 0), new BlockPos(7, 67, 0), Facing.SOUTH);

    private TestActors() {
    }

    public static FakePlayer admin() {
        return new FakePlayer("admin", EnumSet.allOf(Permission.class));
    }

    public static FakePlayer player(Permission... permissions) {
        Set<Permission> set = EnumSet.noneOf(Permission.class);
        set.addAll(List.of(permissions));
        return new FakePlayer("player", set);
    }

    /** Player that records every packet it receives. */
    public static final class FakePlayer implements PlayerHandle {
        private final UUID id = UUID.randomUUID();
        private final String name;
        private final Set<Permission> permissions;
        private final List<Packet> received = new ArrayList<>();
        public String dimension = OVERWORLD;
        public double x = 4;
        public double y = 65;
        public double z = 5;

        FakePlayer(String name, Set<Permission> permissions) {
            this.name = name;
            this.permissions = permissions;
        }

        @Override
        public UUID id() {
            return id;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public boolean hasPermission(Permission permission) {
            return permissions.contains(permission);
        }

        @Override
        public String dimension() {
            return dimension;
        }

        @Override
        public double x() {
            return x;
        }

        @Override
        public double y() {
            return y;
        }

        @Override
        public double z() {
            return z;
        }

        @Override
        public synchronized void send(byte[] packet) {
            received.add(PacketCodec.decodeClientbound(packet).orElseThrow());
        }

        public synchronized List<Packet> received() {
            return List.copyOf(received);
        }

        public synchronized <T extends Packet> List<T> received(Class<T> type) {
            return received.stream().filter(type::isInstance).map(type::cast).toList();
        }

        public synchronized void clear() {
            received.clear();
        }
    }

    public static final ServerLog SILENT_LOG = new ServerLog() {
        @Override
        public void info(String message) {
        }

        @Override
        public void warn(String message) {
        }

        @Override
        public void error(String message, Throwable cause) {
        }
    };
}
