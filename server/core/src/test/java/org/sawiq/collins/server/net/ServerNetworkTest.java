package org.sawiq.collins.server.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.sawiq.collins.domain.access.Permission;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.protocol.ProtocolVersion;
import org.sawiq.collins.protocol.action.ActionKind;
import org.sawiq.collins.protocol.action.ScreenAction;
import org.sawiq.collins.protocol.model.ClientCapabilities;
import org.sawiq.collins.protocol.packet.PacketCodec;
import org.sawiq.collins.protocol.packet.ResultCode;
import org.sawiq.collins.protocol.packet.clientbound.ClientboundPackets;
import org.sawiq.collins.protocol.packet.serverbound.ServerboundPackets;
import org.sawiq.collins.server.TestActors;
import org.sawiq.collins.server.TestActors.FakePlayer;
import org.sawiq.collins.server.config.ServerRules;
import org.sawiq.collins.server.screen.ScreenService;
import org.sawiq.collins.server.share.ShareService;

class ServerNetworkTest {

    private final AtomicLong now = new AtomicLong(1_000_000);
    private final ScreenService screens = new ScreenService(ServerRules.DEFAULTS, now::get);
    private final ShareService shares = new ShareService(screens, now::get);
    private final ServerNetwork network = new ServerNetwork(screens, shares, now::get, "2.0.0-test", TestActors.SILENT_LOG);
    private final FakePlayer admin = TestActors.admin();
    private final Screen screen = screens.create(admin, "cinema", TestActors.OVERWORLD, TestActors.WALL).screen().orElseThrow();

    private void handshake(FakePlayer player) {
        network.onJoin(player);
        network.onPacket(player, PacketCodec.encodeServerbound(new ServerboundPackets.Hello(
                ProtocolVersion.MIN_SUPPORTED, ProtocolVersion.CURRENT, "2.0.0", "fabric", "1.21.11", "ru_ru",
                new ClientCapabilities("ok", 16384, List.of(), 3))));
    }

    @Test
    void helloIsAnsweredWithWelcomeAndSnapshot() {
        handshake(admin);

        assertEquals(1, admin.received(ClientboundPackets.Welcome.class).size());
        ClientboundPackets.ScreenSnapshot snapshot = admin.received(ClientboundPackets.ScreenSnapshot.class).getFirst();
        assertTrue(snapshot.replaceAll());
        assertEquals(screen.id(), snapshot.screens().getFirst().id());
    }

    @Test
    void playersWithoutHandshakeReceiveNothing() {
        FakePlayer vanilla = TestActors.player();
        network.onJoin(vanilla);

        screens.apply(admin, screen.id(), ScreenService.ANY_REVISION, new ScreenAction.Pause());

        assertTrue(vanilla.received().isEmpty());
    }

    @Test
    void changesReachViewersInTheSameDimensionOnly() {
        FakePlayer viewer = TestActors.player();
        FakePlayer nether = TestActors.player();
        nether.dimension = "minecraft:the_nether";
        handshake(viewer);
        handshake(nether);
        viewer.clear();
        nether.clear();

        screens.apply(admin, screen.id(), ScreenService.ANY_REVISION, new ScreenAction.SetMedia(MediaRef.of("https://a.example/1.mp4")));

        assertEquals(1, viewer.received(ClientboundPackets.TimelineUpdate.class).size());
        assertTrue(nether.received().isEmpty());
    }

    @Test
    void editorShowsOnlyAllowedActions() {
        FakePlayer controller = TestActors.player(Permission.SCREEN_CONTROL);
        handshake(controller);

        network.onPacket(controller, PacketCodec.encodeServerbound(new ServerboundPackets.OpenEditor(1, screen.id())));

        var opened = controller.received(ClientboundPackets.EditorOpened.class).getFirst();
        assertEquals(ResultCode.OK, opened.result());
        var allowed = opened.view().orElseThrow().allowedActions();
        assertTrue(allowed.contains(ActionKind.PLAY));
        assertTrue(!allowed.contains(ActionKind.DELETE));
    }

    @Test
    void editorIsRefusedFromFarAway() {
        FakePlayer far = TestActors.player(Permission.SCREEN_CONTROL, Permission.SCREEN_EDIT);
        far.x = 5_000;
        handshake(far);

        network.onPacket(far, PacketCodec.encodeServerbound(new ServerboundPackets.OpenEditor(1, screen.id())));

        assertEquals(ResultCode.TOO_FAR, far.received(ClientboundPackets.EditorOpened.class).getFirst().result());
    }

    @Test
    void adminMenuReachesScreensAnywhereInTheDimension() {
        FakePlayer far = TestActors.admin();
        far.x = 5_000;
        handshake(far);

        network.onPacket(far, PacketCodec.encodeServerbound(new ServerboundPackets.OpenEditor(1, screen.id())));

        assertEquals(ResultCode.OK, far.received(ClientboundPackets.EditorOpened.class).getFirst().result());
    }

    @Test
    void conflictingActionReturnsCurrentState() {
        handshake(admin);
        screens.apply(admin, screen.id(), ScreenService.ANY_REVISION, new ScreenAction.Rename("newer"));
        admin.clear();

        network.onPacket(admin, PacketCodec.encodeServerbound(
                new ServerboundPackets.PerformAction(9, screen.id(), screen.revision(), new ScreenAction.Rename("stale"))));

        assertEquals(ResultCode.CONFLICT, admin.received(ClientboundPackets.ActionResult.class).getFirst().result());
        assertEquals("newer", admin.received(ClientboundPackets.ScreenUpsert.class).getFirst().screen().name());
    }

    @Test
    void actionsAreRateLimited() {
        handshake(admin);
        admin.clear();

        for (int i = 0; i < 40; i++) {
            network.onPacket(admin, PacketCodec.encodeServerbound(
                    new ServerboundPackets.PerformAction(i, screen.id(), 0, new ScreenAction.Pause())));
        }

        assertTrue(admin.received(ClientboundPackets.ActionResult.class).stream()
                .anyMatch(r -> r.result() == ResultCode.RATE_LIMITED));
    }

    @Test
    void clockPingIsEchoedWithServerTime() {
        handshake(admin);

        network.onPacket(admin, PacketCodec.encodeServerbound(new ServerboundPackets.ClockPing(77, 123)));

        assertEquals(new ClientboundPackets.ClockPong(77, 123, now.get()), admin.received(ClientboundPackets.ClockPong.class).getFirst());
    }

    @Test
    void approvedShareChangesMediaAndNotifiesRequester() {
        FakePlayer guest = TestActors.player(Permission.SHARE_REQUEST);
        handshake(guest);
        handshake(admin);

        network.onPacket(guest, PacketCodec.encodeServerbound(new ServerboundPackets.RequestShare(1, screen.id(),
                MediaRef.of("https://rutube.ru/video/0123456789abcdef0123456789abcdef/"))));
        var request = admin.received(ClientboundPackets.ShareRequested.class).getFirst();
        network.onPacket(admin, PacketCodec.encodeServerbound(new ServerboundPackets.AnswerShare(request.shareId(), true)));

        assertEquals("https://rutube.ru/video/0123456789abcdef0123456789abcdef/", screens.find(screen.id()).orElseThrow().media().url());
        assertTrue(guest.received(ClientboundPackets.Notice.class).stream().anyMatch(n -> n.key().equals("collins.share.approved")));
    }

    @Test
    void garbageFromAClientIsIgnored() {
        handshake(admin);

        for (int i = 0; i < 50; i++) {
            network.onPacket(admin, new byte[] {4, (byte) 0xFF, (byte) 0xFF});
        }

        assertTrue(screens.find(screen.id()).isPresent());
    }

    @Test
    void floodOfMalformedPacketsMutesThePlayerUntilTheyReconnect() {
        FakePlayer spammer = TestActors.player();
        handshake(spammer);
        byte[] valid = PacketCodec.encodeServerbound(new ServerboundPackets.OpenEditor(1, screen.id()));
        byte[] truncated = java.util.Arrays.copyOf(valid, valid.length - 3);
        for (int i = 0; i < 25; i++) {
            network.onPacket(spammer, truncated);
        }
        spammer.clear();

        network.onPacket(spammer, PacketCodec.encodeServerbound(new ServerboundPackets.RequestResync()));

        assertTrue(spammer.received().isEmpty());
    }

    @Test
    void snapshotRequestsAreLimited() {
        FakePlayer viewer = TestActors.player();
        handshake(viewer);
        viewer.clear();

        for (int i = 0; i < 50; i++) {
            network.onPacket(viewer, PacketCodec.encodeServerbound(new ServerboundPackets.RequestResync()));
        }

        assertTrue(viewer.received(ClientboundPackets.ScreenSnapshot.class).size() <= 3);
    }

    @Test
    void aViewerAloneWithOthersAroundCannotEndTheVideo() {
        FakePlayer viewer = TestActors.player();
        FakePlayer other = TestActors.player();
        handshake(viewer);
        handshake(other);
        screens.apply(admin, screen.id(), ScreenService.ANY_REVISION, new ScreenAction.SetMedia(MediaRef.of("https://a.example/1.mp4")));

        network.onPacket(viewer, PacketCodec.encodeServerbound(
                new ServerboundPackets.ReportDuration(screen.id(), "https://a.example/1.mp4", 1)));

        assertFalse(screens.find(screen.id()).orElseThrow().timeline().hasKnownDuration());
    }

    @Test
    void floodsAreDroppedBeforeAnyWorkAndTheBudgetRefills() {
        FakePlayer spammer = TestActors.player();
        int admitted = 0;
        for (int i = 0; i < 1_000; i++) {
            if (network.admit(spammer.id())) {
                admitted++;
            }
        }
        assertEquals(200, admitted);

        now.addAndGet(10_000);
        assertTrue(network.admit(spammer.id()));
    }
}
