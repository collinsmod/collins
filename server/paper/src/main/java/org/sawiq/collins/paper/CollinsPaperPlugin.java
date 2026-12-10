package org.sawiq.collins.paper;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.protocol.ProtocolVersion;
import org.sawiq.collins.server.CollinsServerRuntime;
import org.sawiq.collins.server.platform.ServerLog;

/**
 * Paper and Folia entry point.
 *
 * <p>Threading follows Folia's model, which is also valid on Paper: player work runs on the player's entity
 * scheduler, the once-per-second tick on the global region scheduler, and disk writes on Collins' own thread.
 */
public final class CollinsPaperPlugin extends JavaPlugin implements Listener, PluginMessageListener {

    private final Map<UUID, PaperPlayerHandle> handles = new ConcurrentHashMap<>();
    private CollinsServerRuntime runtime;
    private ScheduledTask tickTask;

    @Override
    public void onEnable() {
        ServerLog log = new JulServerLog();
        try {
            runtime = CollinsServerRuntime.start(getDataFolder().toPath(), getPluginMeta().getVersion(), log);
        } catch (IOException e) {
            getLogger().log(Level.SEVERE, "Collins could not load its data and stays disabled to avoid overwriting it", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        importLegacyScreens(log);

        getServer().getMessenger().registerOutgoingPluginChannel(this, ProtocolVersion.CHANNEL);
        getServer().getMessenger().registerIncomingPluginChannel(this, ProtocolVersion.CHANNEL, this);
        getServer().getPluginManager().registerEvents(this, this);
        for (Player online : getServer().getOnlinePlayers()) {
            runtime.network().onJoin(handleFor(online));
        }

        PaperCommandBridge bridge = new PaperCommandBridge(runtime::reloadConfig);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register(runtime.commands(bridge).build("collins"), "Collins screens", List.of("col")));

        tickTask = getServer().getGlobalRegionScheduler().runAtFixedRate(this, task -> runtime.tick(), 20L, 20L);
    }

    @Override
    public void onDisable() {
        if (tickTask != null) {
            tickTask.cancel();
        }
        getServer().getMessenger().unregisterIncomingPluginChannel(this);
        getServer().getMessenger().unregisterOutgoingPluginChannel(this);
        if (runtime != null) {
            runtime.close();
        }
        handles.clear();
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!ProtocolVersion.CHANNEL.equals(channel) || runtime == null || !runtime.network().admit(player.getUniqueId())) {
            return;
        }
        byte[] copy = message.clone();
        PaperPlayerHandle handle = handleFor(player);
        player.getScheduler().run(this, task -> runtime.network().onPacket(handle, copy), null);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        runtime.network().onJoin(handleFor(event.getPlayer()));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        handles.remove(id);
        runtime.network().onQuit(id);
        runtime.selections().clear(id);
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        runtime.network().onDimensionChanged(handleFor(event.getPlayer()));
    }

    private PaperPlayerHandle handleFor(Player player) {
        return handles.computeIfAbsent(player.getUniqueId(), id -> new PaperPlayerHandle(this, player));
    }

    private void importLegacyScreens(ServerLog log) {
        List<Screen> legacy = new LegacyV1Importer(getDataFolder(), log).read(System.currentTimeMillis());
        int imported = runtime.importIfEmpty(legacy);
        if (imported > 0) {
            log.info("Imported " + imported + " screens from Collins 1.x (screens.yml is kept as a backup)");
        }
    }

    /** Routes core logging to the plugin's logger. */
    private final class JulServerLog implements ServerLog {
        @Override
        public void info(String message) {
            getLogger().info(message);
        }

        @Override
        public void warn(String message) {
            getLogger().warning(message);
        }

        @Override
        public void error(String message, Throwable cause) {
            getLogger().log(Level.SEVERE, message, cause);
        }
    }
}
