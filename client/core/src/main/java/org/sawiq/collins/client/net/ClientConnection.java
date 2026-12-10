package org.sawiq.collins.client.net;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import org.sawiq.collins.client.screen.ClientScreens;
import org.sawiq.collins.client.sync.ClockSync;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.screen.ScreenId;
import org.sawiq.collins.protocol.ProtocolException;
import org.sawiq.collins.protocol.ProtocolVersion;
import org.sawiq.collins.protocol.action.ScreenAction;
import org.sawiq.collins.protocol.model.ClientCapabilities;
import org.sawiq.collins.protocol.model.ServerFeature;
import org.sawiq.collins.protocol.packet.Packet;
import org.sawiq.collins.protocol.packet.PacketCodec;
import org.sawiq.collins.protocol.packet.ResultCode;
import org.sawiq.collins.protocol.packet.clientbound.ClientboundPackets;
import org.sawiq.collins.protocol.packet.serverbound.ServerboundPackets;

/**
 * Client half of the Collins channel for one server connection.
 *
 * <p>Created on join and discarded on disconnect, so no state leaks between servers. Requests that expect an
 * answer return futures; they complete when the answer arrives or fail when the connection closes.
 */
public final class ClientConnection {

    /** How often the clock is re-sampled after the initial burst. */
    private static final long CLOCK_INTERVAL_MS = 30_000;
    private static final int INITIAL_CLOCK_SAMPLES = 5;
    private static final long ANSWER_TIMEOUT_SECONDS = 15;

    /** Sends one encoded serverbound packet on the Collins channel. */
    @FunctionalInterface
    public interface PacketSender {
        void send(byte[] packet);
    }

    /** Everything the UI may want to hear about besides screens. */
    public interface Events {
        default void onWelcome(ClientboundPackets.Welcome welcome) {
        }

        default void onNotice(String key, List<String> args) {
        }

        default void onShareRequested(ClientboundPackets.ShareRequested request) {
        }

        default void onShareClosed(UUID shareId) {
        }

        default void onPlaylistUpdate(ClientboundPackets.PlaylistUpdate update) {
        }
    }

    private final PacketSender sender;
    private final LongSupplier clock;
    private final ClientScreens screens = new ClientScreens();
    private static final System.Logger LOG = System.getLogger("Collins");

    private final ClockSync clockSync = new ClockSync();
    private final List<Events> events = new CopyOnWriteArrayList<>();
    private final Map<Integer, CompletableFuture<ClientboundPackets.EditorOpened>> pendingEditors = new ConcurrentHashMap<>();
    private final Map<Integer, CompletableFuture<ClientboundPackets.ActionResult>> pendingActions = new ConcurrentHashMap<>();
    private final Map<Integer, Long> pendingPings = new ConcurrentHashMap<>();
    private final AtomicInteger nextId = new AtomicInteger(1);
    private volatile Optional<ClientboundPackets.Welcome> welcome = Optional.empty();
    private long nextClockSampleMs;
    private int clockSamplesSent;

    public ClientConnection(PacketSender sender, LongSupplier clock) {
        this.sender = sender;
        this.clock = clock;
    }

    public ClientScreens screens() {
        return screens;
    }

    public ClockSync clockSync() {
        return clockSync;
    }

    public void addEvents(Events listener) {
        events.add(listener);
    }

    public boolean isConnected() {
        return welcome.isPresent();
    }

    public Set<ServerFeature> features() {
        return welcome.map(ClientboundPackets.Welcome::features).orElse(EnumSet.noneOf(ServerFeature.class));
    }

    public int maxVideoHeight() {
        return welcome.map(ClientboundPackets.Welcome::maxVideoHeight).orElse(0);
    }

    /** Sends the hello; call once the channel is known to be open. */
    public void sayHello(String modVersion, String loader, String minecraftVersion, String locale, ClientCapabilities capabilities) {
        send(new ServerboundPackets.Hello(ProtocolVersion.MIN_SUPPORTED, ProtocolVersion.CURRENT, modVersion, loader,
                minecraftVersion, locale, capabilities));
    }

    /** Call every client tick; sends clock probes on a schedule once connected. */
    public void tick() {
        if (!isConnected()) {
            return;
        }
        long now = clock.getAsLong();
        if (now < nextClockSampleMs) {
            return;
        }
        int nonce = nextId.getAndIncrement();
        pendingPings.put(nonce, now);
        send(new ServerboundPackets.ClockPing(nonce, now));
        clockSamplesSent++;
        nextClockSampleMs = now + (clockSamplesSent < INITIAL_CLOCK_SAMPLES ? 300 : CLOCK_INTERVAL_MS);
    }

    public void onPacket(byte[] bytes) {
        Optional<Packet> decoded;
        try {
            decoded = PacketCodec.decodeClientbound(bytes);
        } catch (ProtocolException e) {
            return;
        }
        try {
            decoded.ifPresent(this::handle);
        } catch (RuntimeException e) {
            // Runs on the game thread: a packet the client cannot make sense of is dropped, not fatal.
            LOG.log(System.Logger.Level.WARNING, "Dropped a Collins packet that could not be handled", e);
        }
    }

    private void handle(Packet packet) {
        switch (packet) {
            case ClientboundPackets.Welcome w -> {
                welcome = Optional.of(w);
                clockSync.seed(w.serverTimeMs(), clock.getAsLong());
                events.forEach(e -> e.onWelcome(w));
            }
            case ClientboundPackets.ClockPong pong -> {
                Long sent = pendingPings.remove(pong.nonce());
                if (sent != null) {
                    clockSync.addSample(sent, pong.serverTimeMs(), clock.getAsLong());
                }
            }
            case ClientboundPackets.ScreenSnapshot s -> screens.applySnapshot(s.replaceAll(), s.screens());
            case ClientboundPackets.ScreenUpsert u -> screens.applyUpsert(u.screen());
            case ClientboundPackets.ScreenRemoved r -> screens.remove(r.screen());
            case ClientboundPackets.TimelineUpdate t -> {
                if (!screens.applyTimeline(t.screen(), t.revision(), t.media(), t.timeline())) {
                    send(new ServerboundPackets.RequestResync());
                }
            }
            case ClientboundPackets.EditorOpened opened -> complete(pendingEditors, opened.requestId(), opened);
            case ClientboundPackets.ActionResult result -> complete(pendingActions, result.requestId(), result);
            case ClientboundPackets.PlaylistUpdate update -> events.forEach(e -> e.onPlaylistUpdate(update));
            case ClientboundPackets.Notice notice -> events.forEach(e -> e.onNotice(notice.key(), notice.args()));
            case ClientboundPackets.ShareRequested request -> events.forEach(e -> e.onShareRequested(request));
            case ClientboundPackets.ShareClosed closed -> events.forEach(e -> e.onShareClosed(closed.shareId()));
            default -> {
            }
        }
    }

    public CompletableFuture<ClientboundPackets.EditorOpened> openEditor(ScreenId screen) {
        int id = nextId.getAndIncrement();
        CompletableFuture<ClientboundPackets.EditorOpened> future = track(pendingEditors, id);
        send(new ServerboundPackets.OpenEditor(id, screen));
        return future;
    }

    public CompletableFuture<ClientboundPackets.ActionResult> perform(ScreenId screen, long expectedRevision, ScreenAction action) {
        int id = nextId.getAndIncrement();
        CompletableFuture<ClientboundPackets.ActionResult> future = track(pendingActions, id);
        send(new ServerboundPackets.PerformAction(id, screen, expectedRevision, action));
        return future;
    }

    public CompletableFuture<ClientboundPackets.ActionResult> requestShare(ScreenId screen, MediaRef media) {
        int id = nextId.getAndIncrement();
        CompletableFuture<ClientboundPackets.ActionResult> future = track(pendingActions, id);
        send(new ServerboundPackets.RequestShare(id, screen, media));
        return future;
    }

    public void answerShare(UUID shareId, boolean approve) {
        send(new ServerboundPackets.AnswerShare(shareId, approve));
    }

    public void reportDuration(ScreenId screen, String mediaUrl, long durationMs) {
        send(new ServerboundPackets.ReportDuration(screen, mediaUrl, durationMs));
    }

    /** Fails every pending request; call on disconnect. */
    public void close() {
        welcome = Optional.empty();
        IllegalStateException closed = new IllegalStateException("Disconnected");
        pendingEditors.values().forEach(f -> f.completeExceptionally(closed));
        pendingActions.values().forEach(f -> f.completeExceptionally(closed));
        pendingEditors.clear();
        pendingActions.clear();
        pendingPings.clear();
        screens.clear();
    }

    /**
     * Registers a request that waits for an answer. The server may drop requests it considers spam without
     * replying, so an unanswered request fails after a while instead of waiting forever.
     */
    private static <T> CompletableFuture<T> track(Map<Integer, CompletableFuture<T>> pending, int requestId) {
        CompletableFuture<T> future = new CompletableFuture<>();
        pending.put(requestId, future);
        future.orTimeout(ANSWER_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .whenComplete((value, error) -> pending.remove(requestId));
        return future;
    }

    private <T> void complete(Map<Integer, CompletableFuture<T>> pending, int requestId, T value) {
        CompletableFuture<T> future = pending.remove(requestId);
        if (future != null) {
            future.complete(value);
        }
    }

    private void send(Packet packet) {
        sender.send(PacketCodec.encodeServerbound(packet));
    }

    /** True when the answer means the request was accepted. */
    public static boolean isOk(ClientboundPackets.ActionResult result) {
        return result.result() == ResultCode.OK;
    }
}
