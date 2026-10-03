package org.sawiq.collins.paper;

import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.sawiq.collins.domain.access.Permission;
import org.sawiq.collins.protocol.ProtocolVersion;
import org.sawiq.collins.server.net.PlayerHandle;

/** Bukkit player behind the platform-neutral handle. Position reads happen on the player's own thread. */
final class PaperPlayerHandle implements PlayerHandle {

    private final Plugin plugin;
    private final Player player;

    PaperPlayerHandle(Plugin plugin, Player player) {
        this.plugin = plugin;
        this.player = player;
    }

    Player player() {
        return player;
    }

    @Override
    public UUID id() {
        return player.getUniqueId();
    }

    @Override
    public String name() {
        return player.getName();
    }

    @Override
    public boolean hasPermission(Permission permission) {
        return player.hasPermission(permission.node());
    }

    @Override
    public String dimension() {
        return PaperWorlds.dimensionOf(player.getWorld());
    }

    @Override
    public double x() {
        return location().getX();
    }

    @Override
    public double y() {
        return location().getY();
    }

    @Override
    public double z() {
        return location().getZ();
    }

    private Location location() {
        return player.getLocation();
    }

    @Override
    public void send(byte[] packet) {
        if (player.isOnline()) {
            player.sendPluginMessage(plugin, ProtocolVersion.CHANNEL, packet);
        }
    }
}
