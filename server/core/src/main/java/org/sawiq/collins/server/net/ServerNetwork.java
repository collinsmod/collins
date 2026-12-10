package org.sawiq.collins.server.net;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import org.sawiq.collins.domain.access.Actor;
import org.sawiq.collins.domain.access.Permission;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.protocol.ProtocolException;
import org.sawiq.collins.protocol.ProtocolVersion;
import org.sawiq.collins.protocol.action.ActionKind;
import org.sawiq.collins.protocol.model.ScreenState;
import org.sawiq.collins.protocol.model.ServerFeature;
import org.sawiq.collins.protocol.packet.Packet;
import org.sawiq.collins.protocol.packet.PacketCodec;
import org.sawiq.collins.protocol.packet.ResultCode;
import org.sawiq.collins.protocol.packet.clientbound.ClientboundPackets;
import org.sawiq.collins.protocol.packet.serverbound.ServerboundPackets;
import org.sawiq.collins.server.platform.ServerLog;
import org.sawiq.collins.server.screen.ActionOutcome;
import org.sawiq.collins.server.screen.ScreenEvent;
import org.sawiq.collins.server.screen.ScreenEventListener;
import org.sawiq.collins.server.screen.ScreenService;
import org.sawiq.collins.server.share.ShareDesk;
import org.sawiq.collins.server.share.ShareIds;
import org.sawiq.collins.server.share.ShareService;

/**
 * Platform-neutral half of the Collins channel: handshake, snapshots, delta broadcasts and editor requests.
 *
 * <p>Only players that completed the handshake receive Collins packets. Updates go to players in the screen's
 * dimension; clients decide themselves what is close enough to play.
 */
public final class ServerNetwork implements ScreenEventListener, ShareDesk {

    /** Keeps a full snapshot batch under the 1 MiB clientbound limit even with maximum-length URLs. */
    private static final int SNAPSHOT_BATCH = 128;

    private final ScreenService screens;
    private final ShareService shares;
    private final LongSupplier clock;
    private final String serverVersion;
    private final ServerLog log;
    private final Map<UUID, PlayerSession> sessions = new ConcurrentHashMap<>();
    /** Raw packet budget per player, checked on the network thread before any work is scheduled. */
    private final Map<UUID, RateLimiter> inbound = new ConcurrentHashMap<>();
    /** A client sends a handful of packets a second at most; this leaves room for bursts like playlist edits. */
    private static final int INBOUND_PER_TEN_SECONDS = 200;

    public ServerNetwork(ScreenService screens, ShareService shares, LongSupplier clock, String serverVersion, ServerLog log) {
        this.screens = screens;
        this.shares = shares;
        this.clock = clock;
        this.serverVersion = serverVersion;
        this.log = log;
        screens.addListener(this);
    }

    public void onJoin(PlayerHandle player) {
        sessions.put(player.id(), new PlayerSession(player, screens.rules().actionsPerTenSeconds(), clock.getAsLong()));
    }

    public void onQuit(UUID playerId) {
        sessions.remove(playerId);
        inbound.remove(playerId);
    }

    /**
     * Whether a raw packet from this player should be handled at all. Thread-safe and cheap, so platforms call
     * it on the network thread and drop floods before they cost the server thread anything.
     */
    public boolean admit(UUID playerId) {
        RateLimiter limiter = inbound.computeIfAbsent(playerId, id -> new RateLimiter(INBOUND_PER_TEN_SECONDS, clock.getAsLong()));
        synchronized (limiter) {
            return limiter.tryAcquire(clock.getAsLong());
        }
    }

    /** Call after a respawn or teleport into another dimension. */
    public void onDimensionChanged(PlayerHandle player) {
        PlayerSession session = sessions.get(player.id());
        if (session != null && session.isReady()) {
            sendSnapshot(session);
        }
    }

    public boolean hasCollins(UUID playerId) {
        PlayerSession session = sessions.get(playerId);
        return session != null && session.isReady();
    }

    /** Handles one packet; nothing a client sends can throw out of here into the server loop. */
    public void onPacket(PlayerHandle player, byte[] bytes) {
        try {
            handlePacket(player, bytes);
        } catch (RuntimeException e) {
            log.warn("Dropped a Collins packet from " + player.name() + " that could not be handled: " + e);
            PlayerSession session = sessions.get(player.id());
            if (session != null) {
                session.recordMalformed();
            }
        }
    }

    private void handlePacket(PlayerHandle player, byte[] bytes) {
        PlayerSession session = sessions.computeIfAbsent(player.id(),
                id -> new PlayerSession(player, screens.rules().actionsPerTenSeconds(), clock.getAsLong()));
        if (session.isMuted()) {
            return;
        }
        Optional<Packet> decoded;
        try {
            decoded = PacketCodec.decodeServerbound(bytes);
        } catch (ProtocolException e) {
            // The session stays, muted: removing it would hand the next packet a fresh session and a reset count.
            if (session.recordMalformed()) {
                log.warn("Ignoring Collins packets from " + player.name() + " until they reconnect: too many malformed packets");
            }
            return;
        }
        if (decoded.isEmpty()) {
            return;
        }
        Packet packet = decoded.get();
        long now = clock.getAsLong();
        boolean cheap = packet instanceof ServerboundPackets.Hello || packet instanceof ServerboundPackets.ClockPing
                || packet instanceof ServerboundPackets.OpenEditor;
        if (cheap && !session.tryRequest(now)) {
            return;
        }
        if (packet instanceof ServerboundPackets.Hello hello) {
            handleHello(session, hello);
            return;
        }
        if (!session.isReady()) {
            return;
        }
        switch (packet) {
            case ServerboundPackets.ClockPing ping ->
                    send(player, new ClientboundPackets.ClockPong(ping.nonce(), ping.clientTimeMs(), clock.getAsLong()));
            case ServerboundPackets.OpenEditor open -> handleOpenEditor(session, open);
            case ServerboundPackets.PerformAction action -> handleAction(session, action);
            case ServerboundPackets.ReportDuration report -> {
                if (session.tryReport(now)) {
                    handleDurationReport(player, report);
                }
            }
            case ServerboundPackets.RequestResync resync -> {
                if (session.tryResync(now)) {
                    sendSnapshot(session);
                }
            }
            case ServerboundPackets.RequestShare request -> handleShareRequest(session, request);
            case ServerboundPackets.AnswerShare answer -> handleShareAnswer(session, answer);
            default -> { }
        }
    }

    /** Housekeeping, about once per second: playlist advances and expired share requests. */
    public void tick() {
        screens.tick();
        for (ShareService.ShareRequest expired : shares.expire()) {
            broadcastToApprovers(new ClientboundPackets.ShareClosed(expired.id()));
        }
    }

    @Override
    public void onScreenEvent(ScreenEvent event) {
        Screen screen = event.screen();
        Packet packet = switch (event) {
            case ScreenEvent.Upserted e -> new ClientboundPackets.ScreenUpsert(ScreenState.of(screen));
            case ScreenEvent.TimelineChanged e ->
                    new ClientboundPackets.TimelineUpdate(screen.id(), screen.revision(), screen.media(), screen.timeline());
            case ScreenEvent.PlaylistChanged e -> new ClientboundPackets.ScreenUpsert(ScreenState.of(screen));
            case ScreenEvent.Removed e -> new ClientboundPackets.ScreenRemoved(screen.id());
        };
        byte[] encoded = PacketCodec.encodeClientbound(packet);
        byte[] playlistUpdate = event instanceof ScreenEvent.PlaylistChanged
                ? PacketCodec.encodeClientbound(new ClientboundPackets.PlaylistUpdate(screen.id(), screen.revision(), screen.playlist()))
                : null;
        for (PlayerSession session : sessions.values()) {
            if (!session.isReady() || !screen.dimension().equals(session.knownDimension())) {
                continue;
            }
            session.player().send(encoded);
            if (playlistUpdate != null && session.openEditor().filter(screen.id()::equals).isPresent()) {
                session.player().send(playlistUpdate);
            }
        }
    }

    private void handleHello(PlayerSession session, ServerboundPackets.Hello hello) {
        int version = ProtocolVersion.negotiate(hello.protocolMin(), hello.protocolMax());
        PlayerHandle player = session.player();
        if (version < 0) {
            send(player, new ClientboundPackets.Notice("collins.notice.incompatible", List.of(serverVersion)));
            return;
        }
        session.accept(version, hello.locale(), hello.capabilities());
        send(player, new ClientboundPackets.Welcome(version, serverVersion, featuresFor(player),
                screens.rules().maxVideoHeight(), clock.getAsLong()));
        sendSnapshot(session);
        if (player.hasPermission(Permission.SHARE_APPROVE)) {
            for (ShareService.ShareRequest request : shares.pending()) {
                send(player, shareNotice(request));
            }
        }
    }

    private Set<ServerFeature> featuresFor(PlayerHandle player) {
        Set<ServerFeature> features = EnumSet.noneOf(ServerFeature.class);
        if (player.hasPermission(Permission.SCREEN_CREATE)) {
            features.add(ServerFeature.CREATE_SCREENS);
        }
        if (player.hasPermission(Permission.ADMIN_MENU)) {
            features.add(ServerFeature.ADMIN_MENU);
        }
        if (screens.rules().allowPlainHttp()) {
            features.add(ServerFeature.PLAIN_HTTP_MEDIA);
        }
        if (player.hasPermission(Permission.SHARE_APPROVE)) {
            features.add(ServerFeature.APPROVE_SHARES);
        }
        if (player.hasPermission(Permission.SHARE_REQUEST)) {
            features.add(ServerFeature.REQUEST_SHARES);
        }
        return features;
    }

    private void sendSnapshot(PlayerSession session) {
        PlayerHandle player = session.player();
        String dimension = player.dimension();
        session.knownDimension(dimension);
        List<ScreenState> states = new ArrayList<>();
        for (Screen screen : screens.inDimension(dimension)) {
            states.add(ScreenState.of(screen));
        }
        boolean first = true;
        for (int start = 0; first || start < states.size(); start += SNAPSHOT_BATCH) {
            List<ScreenState> batch = states.subList(start, Math.min(states.size(), start + SNAPSHOT_BATCH));
            send(player, new ClientboundPackets.ScreenSnapshot(first, batch));
            first = false;
        }
    }

    private void handleOpenEditor(PlayerSession session, ServerboundPackets.OpenEditor open) {
        PlayerHandle player = session.player();
        Optional<Screen> found = screens.find(open.screen());
        if (found.isEmpty() || !found.get().dimension().equals(player.dimension())) {
            send(player, ClientboundPackets.EditorOpened.denied(open.requestId(), ResultCode.NOT_FOUND));
            return;
        }
        Screen screen = found.get();
        if (!isWithinReach(player, screen)) {
            send(player, ClientboundPackets.EditorOpened.denied(open.requestId(), ResultCode.TOO_FAR));
            return;
        }
        session.openEditor(screen.id());
        var view = new ClientboundPackets.EditorOpened.EditorView(ScreenState.of(screen), screen.playlist(),
                screens.allowedActions(player, screen));
        send(player, new ClientboundPackets.EditorOpened(open.requestId(), ResultCode.OK, Optional.of(view)));
    }

    private void handleAction(PlayerSession session, ServerboundPackets.PerformAction request) {
        PlayerHandle player = session.player();
        if (!session.tryAction(clock.getAsLong())) {
            send(player, new ClientboundPackets.ActionResult(request.requestId(), ResultCode.RATE_LIMITED, "collins.error.rate_limited"));
            return;
        }
        Optional<Screen> target = screens.find(request.screen());
        if (target.isPresent() && !isWithinReach(player, target.get())) {
            send(player, new ClientboundPackets.ActionResult(request.requestId(), ResultCode.TOO_FAR, "collins.error.too_far"));
            return;
        }
        ActionOutcome outcome = screens.apply(player, request.screen(), request.expectedRevision(), request.action());
        send(player, new ClientboundPackets.ActionResult(request.requestId(), outcome.code(), outcome.messageKey()));
        if (outcome.code() == ResultCode.CONFLICT) {
            outcome.screen().ifPresent(current -> {
                send(player, new ClientboundPackets.ScreenUpsert(ScreenState.of(current)));
                send(player, new ClientboundPackets.PlaylistUpdate(current.id(), current.revision(), current.playlist()));
            });
        }
    }

    /** Only reports from the screen's dimension count, and they carry whether this player could control it. */
    private void handleDurationReport(PlayerHandle player, ServerboundPackets.ReportDuration report) {
        Optional<Screen> screen = screens.find(report.screen());
        if (screen.isEmpty() || !screen.get().dimension().equals(player.dimension())) {
            return;
        }
        Set<ActionKind> allowed = screens.allowedActions(player, screen.get());
        boolean trusted = allowed.contains(ActionKind.SEEK) || allowed.contains(ActionKind.SET_MEDIA);
        boolean soleViewer = sessions.values().stream()
                .filter(s -> s.isReady() && !s.isMuted() && !s.player().id().equals(player.id()))
                .noneMatch(s -> screen.get().dimension().equals(s.knownDimension()));
        screens.reportDuration(report.screen(), report.mediaUrl(), report.durationMs(),
                new ScreenService.DurationReporter(player.id(), trusted, soleViewer));
    }

    private void handleShareRequest(PlayerSession session, ServerboundPackets.RequestShare request) {
        PlayerHandle player = session.player();
        if (!session.tryAction(clock.getAsLong())) {
            send(player, new ClientboundPackets.ActionResult(request.requestId(), ResultCode.RATE_LIMITED, "collins.error.rate_limited"));
            return;
        }
        Optional<Screen> screen = screens.find(request.screen());
        if (screen.isEmpty()) {
            send(player, new ClientboundPackets.ActionResult(request.requestId(), ResultCode.NOT_FOUND, "collins.error.not_found"));
            return;
        }
        ShareService.Submission submission = shares.submit(player, screen.get(), request.media());
        send(player, new ClientboundPackets.ActionResult(request.requestId(), submission.code(), submission.messageKey()));
        submission.request().ifPresent(pending -> {
            broadcastToApprovers(shareNotice(pending));
            log.info(player.name() + " asks to show " + pending.media().url() + " on screen \"" + pending.screen().name()
                    + "\"; answer with /collins share approve|decline " + ShareIds.shortId(pending.id()));
        });
    }

    private void handleShareAnswer(PlayerSession session, ServerboundPackets.AnswerShare answer) {
        PlayerHandle approver = session.player();
        switch (answerShare(approver, answer.shareId(), answer.approve())) {
            case ShareService.Forbidden f -> send(approver, new ClientboundPackets.Notice("collins.error.forbidden", List.of()));
            case ShareService.Gone g -> send(approver, new ClientboundPackets.ShareClosed(answer.shareId()));
            case ShareService.Declined d -> { }
            case ShareService.Approved a -> {
                if (!a.outcome().isSuccess()) {
                    send(approver, new ClientboundPackets.Notice(a.outcome().messageKey(), List.of()));
                }
            }
        }
    }

    @Override
    public List<ShareService.ShareRequest> pendingShares() {
        return shares.pending();
    }

    /** Approvers' lists are closed and the requester gets the verdict. */
    @Override
    public ShareService.AnswerResult answerShare(Actor approver, UUID shareId, boolean approve) {
        ShareService.AnswerResult result = shares.answer(approver, shareId, approve);
        switch (result) {
            case ShareService.Declined d -> {
                broadcastToApprovers(new ClientboundPackets.ShareClosed(d.request().id()));
                notifyPlayer(d.request().requesterId(), new ClientboundPackets.Notice("collins.share.declined",
                        List.of(d.request().screen().name())));
            }
            case ShareService.Approved a -> {
                broadcastToApprovers(new ClientboundPackets.ShareClosed(a.request().id()));
                String key = a.outcome().isSuccess() ? "collins.share.approved" : a.outcome().messageKey();
                notifyPlayer(a.request().requesterId(), new ClientboundPackets.Notice(key, List.of(a.request().screen().name())));
            }
            case ShareService.Forbidden f -> { }
            case ShareService.Gone g -> { }
        }
        return result;
    }

    private ClientboundPackets.ShareRequested shareNotice(ShareService.ShareRequest request) {
        return new ClientboundPackets.ShareRequested(request.id(), request.requesterName(), request.screen().id(),
                request.screen().name(), request.media(), request.expiresAtMs());
    }

    private void broadcastToApprovers(Packet packet) {
        byte[] encoded = PacketCodec.encodeClientbound(packet);
        for (PlayerSession session : sessions.values()) {
            if (session.isReady() && session.player().hasPermission(Permission.SHARE_APPROVE)) {
                session.player().send(encoded);
            }
        }
    }

    private void notifyPlayer(UUID playerId, Packet packet) {
        PlayerSession session = sessions.get(playerId);
        if (session != null && session.isReady()) {
            send(session.player(), packet);
        }
    }

    /** Admins with the menu permission control every screen of their dimension from the screen list. */
    private boolean isWithinReach(PlayerHandle player, Screen screen) {
        if (player.isConsole() || !screen.dimension().equals(player.dimension())) {
            return player.isConsole();
        }
        if (player.hasPermission(Permission.ADMIN_MENU)) {
            return true;
        }
        double reach = screens.rules().editorReachBlocks();
        return screen.bounds().distanceSquaredTo(player.x(), player.y(), player.z()) <= reach * reach;
    }

    private static void send(PlayerHandle player, Packet packet) {
        player.send(PacketCodec.encodeClientbound(packet));
    }
}
