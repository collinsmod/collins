package org.sawiq.collins.mc;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.sawiq.collins.client.media.MediaDescriptor;
import org.sawiq.collins.client.media.NativeHttpFetcher;
import org.sawiq.collins.client.media.NativeLibrary;
import org.sawiq.collins.client.net.ClientConnection;
import org.sawiq.collins.client.resolve.DirectResolver;
import org.sawiq.collins.client.resolve.QualityPolicy;
import org.sawiq.collins.client.resolve.ResolverChain;
import org.sawiq.collins.client.resolve.platform.RuTubeResolver;
import org.sawiq.collins.client.resolve.platform.ShareLinkResolver;
import org.sawiq.collins.client.resolve.platform.TwitchResolver;
import org.sawiq.collins.client.resolve.platform.VimeoResolver;
import org.sawiq.collins.client.resolve.platform.VkResolver;
import org.sawiq.collins.client.resolve.platform.YouTubeResolver;
import org.sawiq.collins.client.sync.WallClock;
import org.sawiq.collins.domain.screen.ScreenId;
import org.sawiq.collins.mc.audio.AudioPump;
import org.sawiq.collins.mc.audio.Occlusion;
import org.sawiq.collins.mc.local.InviteManager;
import org.sawiq.collins.mc.local.LocalScreens;
import org.sawiq.collins.mc.compat.GuiAccess;
import org.sawiq.collins.mc.compat.McCompat;
import org.sawiq.collins.mc.compat.WorldCanvas;
import org.sawiq.collins.mc.playback.PlaybackManager;
import org.sawiq.collins.mc.playback.PlayerContext;
import org.sawiq.collins.mc.playback.ScreenPlayer;
import org.sawiq.collins.mc.share.ShareInbox;
import org.sawiq.collins.mc.ui.EditorScreen;
import org.sawiq.collins.mc.ui.kit.Ui;
import org.sawiq.collins.protocol.model.ClientCapabilities;
import org.sawiq.collins.protocol.model.ScreenState;
import org.sawiq.collins.protocol.model.ServerFeature;
import org.sawiq.collins.protocol.packet.clientbound.ClientboundPackets;
import org.sawiq.collins.server.command.SelectionStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The client side of Collins, shared by every loader.
 *
 * <p>One instance lives for the whole game; a {@link ClientConnection} and a {@link PlaybackManager} live for
 * one server connection. Every method runs on the client thread unless noted.
 */
public final class CollinsClient {

    public static final Logger LOG = LoggerFactory.getLogger("Collins");
    private static final double EDITOR_REACH = 48;

    private static CollinsClient instance;

    private final LoaderBridge bridge;
    private final Path configFile;
    private final AudioPump audio = new AudioPump();
    private final CollinsKeys keys = new CollinsKeys();
    private ClientConfig config;
    private ResolverChain resolver;
    /** Written on the client thread, read by the disconnect hook on the network thread. */
    private volatile ClientConnection connection;
    private PlaybackManager playback;
    private LocalScreens localScreens;
    private final InviteManager invites = new InviteManager(new InviteHost());
    private final SelectionStore selections = new SelectionStore();
    private final ShareInbox shares = new ShareInbox(this::connection);
    private boolean helloSent;
    private int ticks;

    private CollinsClient(LoaderBridge bridge) {
        this.bridge = bridge;
        this.configFile = bridge.configDirectory().resolve("collins").resolve("client.properties");
        this.config = ClientConfig.load(configFile);
    }

    /** Creates the single client instance; called by the loader entrypoint. */
    public static synchronized CollinsClient init(LoaderBridge bridge) {
        if (instance == null) {
            instance = new CollinsClient(bridge);
            instance.loadNativesInBackground();
            Ui.warmUp();
        }
        return instance;
    }

    public static Optional<CollinsClient> get() {
        return Optional.ofNullable(instance);
    }

    public CollinsKeys keys() {
        return keys;
    }

    public ClientConfig config() {
        return config;
    }

    public void updateConfig(ClientConfig newConfig) {
        config = newConfig;
        newConfig.save(configFile);
        rebuildResolver();
        if (playback != null) {
            playback.setBudget(new PlaybackManager.Budget(newConfig.maxActive(), newConfig.maxDistance()));
        }
    }

    public Optional<ClientConnection> connection() {
        return Optional.ofNullable(connection);
    }

    public Optional<PlaybackManager> playback() {
        return Optional.ofNullable(playback);
    }

    public Optional<LocalScreens> localScreens() {
        return Optional.ofNullable(localScreens);
    }

    public ShareInbox shares() {
        return shares;
    }

    public InviteManager invites() {
        return invites;
    }

    public SelectionStore selections() {
        return selections;
    }

    /** True when the connected server runs Collins (screens and editing go through it). */
    public boolean serverHasCollins() {
        return connection != null && connection.isConnected();
    }

    private void loadNativesInBackground() {
        Thread loader = new Thread(() -> {
            Path cache = bridge.gameDirectory().resolve("collins").resolve("natives");
            NativeLibrary.Status status = NativeLibrary.load(cache);
            if (status.loaded()) {
                LOG.info("Collins media engine ready ({})", status.libavVersion());
            } else {
                LOG.warn("Collins media engine unavailable: {}", status.reason());
            }
            // The resolver is built on the next client tick: NeoForge constructs mods before Minecraft exists.
        }, "Collins-Natives");
        loader.setDaemon(true);
        loader.start();
    }

    private void rebuildResolver() {
        if (resolver != null) {
            resolver.close();
        }
        boolean plainHttp = connection != null && connection.features().contains(ServerFeature.PLAIN_HTTP_MEDIA);
        resolver = new ResolverChain(
                List.of(new YouTubeResolver(), new VkResolver(), new RuTubeResolver(), new TwitchResolver(), new VimeoResolver(),
                        new ShareLinkResolver(), new DirectResolver()),
                new NativeHttpFetcher(config.network(plainHttp)),
                System::currentTimeMillis);
    }

    // ---- connection lifecycle ----

    public void onJoin() {
        onDisconnect();
        connection = new ClientConnection(bridge::sendToServer, WallClock::nowMs);
        playback = new PlaybackManager(new Context(), new PlaybackManager.Budget(config.maxActive(), config.maxDistance()));
        connection.screens().addListener(playback);
        LocalPlayer self = Minecraft.getInstance().player;
        java.util.UUID selfId = self != null ? self.getUUID() : new java.util.UUID(0, 1);
        String selfName = self != null ? McCompat.profileName(self.getGameProfile()) : "player";
        localScreens = new LocalScreens(bridge.configDirectory().resolve("collins").resolve("local-screens")
                .resolve(McCompat.worldKey() + ".json"), selfId, selfName, playback);
        connection.addEvents(new ClientConnection.Events() {
            @Override
            public void onWelcome(ClientboundPackets.Welcome welcome) {
                LOG.info("Server runs Collins {} (protocol {})", welcome.serverVersion(), welcome.protocolVersion());
            }

            @Override
            public void onNotice(String key, List<String> args) {
                Minecraft minecraft = Minecraft.getInstance();
                minecraft.execute(() -> GuiAccess.showInChat(
                        net.minecraft.network.chat.Component.translatable(key, args.toArray())));
            }

            @Override
            public void onShareRequested(ClientboundPackets.ShareRequested request) {
                Minecraft.getInstance().execute(() -> shares.onRequested(request));
            }

            @Override
            public void onShareClosed(java.util.UUID shareId) {
                Minecraft.getInstance().execute(() -> shares.onClosed(shareId));
            }
        });
        helloSent = false;
        maybeSayHello();
    }

    /** The server announced its channels; it may only now be ready for our hello. */
    public void onChannelsChanged() {
        maybeSayHello();
    }

    private void maybeSayHello() {
        if (connection == null || helloSent || !bridge.serverHasCollins()) {
            return;
        }
        helloSent = true;
        LOG.debug("Collins channel is open, sending hello");
        NativeLibrary.Status natives = NativeLibrary.status();
        String locale = Minecraft.getInstance().options.languageCode;
        connection.sayHello(bridge.modVersion(), bridge.loaderName(), bridge.minecraftVersion(), locale,
                new ClientCapabilities(natives.loaded() ? "ok" : natives.reason(), 16384, List.of(), config.maxActive()));
    }

    public void onPayload(byte[] payload) {
        if (connection != null) {
            connection.onPacket(payload);
        }
    }

    public void onDisconnect() {
        Minecraft minecraft = Minecraft.getInstance();
        if (!minecraft.isSameThread()) {
            // Fabric fires this on the network thread, but textures and OpenAL sources must be freed on the render
            // thread. A join that got there first already cleaned up, and its new connection must survive.
            ClientConnection closing = connection;
            minecraft.execute(() -> {
                if (connection == closing) {
                    onDisconnect();
                }
            });
            return;
        }
        if (localScreens != null) {
            localScreens.close();
            localScreens = null;
        }
        if (playback != null) {
            playback.close();
            playback = null;
        }
        if (connection != null) {
            connection.close();
            connection = null;
        }
        shares.clear();
        helloSent = false;
    }

    // ---- per frame / per tick ----

    public void tick() {
        if (resolver == null && NativeLibrary.status().loaded()) {
            rebuildResolver();
        }
        if (connection == null) {
            return;
        }
        maybeSayHello();
        connection.tick();
        if (localScreens != null && ++ticks % 20 == 0) {
            localScreens.tick();
        }
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || playback == null) {
            return;
        }
        keys.tick();
        boolean canPlay = config.enabled() && NativeLibrary.status().loaded() && resolver != null;
        playback.setBudget(new PlaybackManager.Budget(canPlay ? config.maxActive() : 0, config.maxDistance()));
        Vec3 eye = player.getEyePosition(1f);
        playback.tick(new PlaybackManager.Viewer(McCompat.dimensionId(player.level()), eye.x, eye.y, eye.z, minecraft.options.fov().get(),
                minecraft.getWindow().getHeight()));
    }

    /** Draws every screen; positions are made camera-relative here. Render thread. */
    public void renderWorld(WorldCanvas canvas, double cameraX, double cameraY, double cameraZ) {
        if (playback == null || !config.enabled()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return;
        }
        double renderDistance = minecraft.options.renderDistance().get() * 16.0;
        playback.render(canvas, McCompat.dimensionId(minecraft.level), cameraX, cameraY, cameraZ, renderDistance);
    }

    /**
     * Shift + right click on a screen opens its editor. Runs before vanilla handles key presses each tick: with an
     * empty hand and no block behind the screen vanilla fires no use event at all, so the click is taken here.
     */
    public void beforeTick() {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (playback == null || connection == null || player == null || !player.isShiftKeyDown() || GuiAccess.currentScreen() != null) {
            return;
        }
        Optional<ScreenPlayer> target = pick(player, minecraft.hitResult);
        if (target.isEmpty()) {
            return;
        }
        boolean clicked = false;
        while (minecraft.options.keyUse.consumeClick()) {
            clicked = true;
        }
        if (clicked) {
            openEditor(target.get().screen().id());
        }
    }

    /**
     * Chat line seen by the player; used to spot invitations.
     *
     * @param sender the signed sender's name, or {@code null} for system and unsigned lines
     * @return false when the line was replaced by an invitation prompt and should not be shown
     */
    public boolean allowChatMessage(String sender, String plainText) {
        return !invites.onChat(sender, plainText);
    }

    public void openEditor(ScreenId screen) {
        if (connection == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (localScreens != null && localScreens.contains(screen)) {
            localScreens.find(screen).ifPresent(local -> GuiAccess.setScreen(
                    EditorScreen.forPersonal(localScreens, ScreenState.of(local))));
            return;
        }
        connection.openEditor(screen).thenAccept(opened -> minecraft.execute(() -> {
            if (connection != null) {
                GuiAccess.setScreen(EditorScreen.forServer(connection, opened));
            }
        }));
    }

    private Optional<ScreenPlayer> pick(LocalPlayer player, HitResult vanillaHit) {
        Vec3 eye = player.getEyePosition(1f);
        Vec3 look = player.getViewVector(1f);
        double[] origin = {eye.x, eye.y, eye.z};
        double[] direction = {look.x, look.y, look.z};
        double blockedAt = vanillaHit != null && vanillaHit.getType() != HitResult.Type.MISS
                ? vanillaHit.getLocation().distanceTo(eye) + 0.05 : Double.MAX_VALUE;
        ScreenPlayer best = null;
        double bestDistance = EDITOR_REACH;
        for (ScreenPlayer candidate : playback.players()) {
            double distance = candidate.geometry().raycast(origin, direction);
            if (distance >= 0 && distance < bestDistance && distance <= blockedAt) {
                best = candidate;
                bestDistance = distance;
            }
        }
        return Optional.ofNullable(best);
    }

    private final class InviteHost implements InviteManager.Host {
        @Override
        public boolean invitesEnabled() {
            return config.invites();
        }

        @Override
        public boolean serverHasCollins() {
            return CollinsClient.this.serverHasCollins();
        }

        @Override
        public Optional<LocalScreens> localScreens() {
            return Optional.ofNullable(localScreens);
        }

        @Override
        public String currentDimension() {
            var level = Minecraft.getInstance().level;
            return level == null ? "" : McCompat.dimensionId(level);
        }
    }

    /** {@link PlayerContext} backed by this client and the current connection. */
    private final class Context implements PlayerContext {
        private final QualityPolicy quality = new QualityPolicy(Set.of());

        @Override
        public ResolverChain resolver() {
            return resolver;
        }

        @Override
        public AudioPump audio() {
            return audio;
        }

        @Override
        public QualityPolicy quality() {
            return quality;
        }

        @Override
        public MediaDescriptor.NetworkSettings network() {
            boolean plainHttp = connection != null && connection.features().contains(ServerFeature.PLAIN_HTTP_MEDIA);
            return config.network(plainHttp);
        }

        @Override
        public MediaDescriptor.HardwareDecode hardwareDecode() {
            return config.hardwareDecode();
        }

        @Override
        public int serverMaxHeight() {
            return connection == null ? 0 : connection.maxVideoHeight();
        }

        @Override
        public int playerMaxHeight() {
            return config.maxHeight();
        }

        @Override
        public String language() {
            String code = Minecraft.getInstance().options.languageCode;
            int underscore = code.indexOf('_');
            return underscore > 0 ? code.substring(0, underscore) : code;
        }

        @Override
        public long nowMs(org.sawiq.collins.protocol.model.ScreenState screen) {
            boolean personal = localScreens != null && localScreens.contains(screen.id());
            return personal || connection == null
                    ? System.currentTimeMillis()
                    : connection.clockSync().serverTime(WallClock.nowMs());
        }

        @Override
        public float volume() {
            return McCompat.mediaVolume() * config.volume();
        }

        @Override
        public double occlusion(double[] from, double[] to) {
            var level = Minecraft.getInstance().level;
            return level == null ? 0 : Occlusion.between(level, from, to);
        }

        @Override
        public boolean mayOpenLocalFile(ScreenState screen) {
            return localScreens != null && localScreens.find(screen.id())
                    .map(local -> local.media().url().equals(screen.media().url()))
                    .orElse(false);
        }

        @Override
        public void reportDuration(ScreenId screen, String mediaUrl, long durationMs) {
            if (localScreens != null && localScreens.contains(screen)) {
                localScreens.reportDuration(screen, mediaUrl, durationMs);
            } else if (connection != null) {
                connection.reportDuration(screen, mediaUrl, durationMs);
            }
        }
    }
}
