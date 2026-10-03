package org.sawiq.collins.protocol.packet;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.playback.Playlist;
import org.sawiq.collins.domain.playback.Timeline;
import org.sawiq.collins.domain.screen.BlockPos;
import org.sawiq.collins.domain.screen.Facing;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.domain.screen.ScreenBounds;
import org.sawiq.collins.domain.screen.ScreenId;
import org.sawiq.collins.domain.screen.ScreenSettings;
import org.sawiq.collins.domain.screen.FitMode;
import org.sawiq.collins.protocol.ProtocolException;
import org.sawiq.collins.protocol.action.ActionKind;
import org.sawiq.collins.protocol.action.ScreenAction;
import org.sawiq.collins.protocol.model.ClientCapabilities;
import org.sawiq.collins.protocol.model.ScreenState;
import org.sawiq.collins.protocol.model.ServerFeature;
import org.sawiq.collins.protocol.packet.clientbound.ClientboundPackets;
import org.sawiq.collins.protocol.packet.serverbound.ServerboundPackets;

class PacketCodecTest {

    private static final ScreenBounds BOUNDS =
            ScreenBounds.of(new BlockPos(-10, 64, 300), new BlockPos(-3, 68, 300), Facing.NORTH);

    private static ScreenState sampleScreen() {
        Screen screen = Screen.create("Кинозал #1", UUID.randomUUID(), "minecraft:overworld", BOUNDS, 1_700_000_000_000L)
                .withMedia(new MediaRef("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "Never Gonna"))
                .withSettings(new ScreenSettings(1.5f, 64, 0.8f, FitMode.FILL, 720))
                .withTimeline(new Timeline(12_345, 1_700_000_000_000L, false, 212_000, true, 3))
                .withPlaylist(new Playlist(List.of(MediaRef.of("https://a.example/1.mp4")), 0, true, false))
                .nextRevision();
        return ScreenState.of(screen);
    }

    static Stream<Packet> serverboundPackets() {
        ScreenId id = ScreenId.random();
        return Stream.of(
                new ServerboundPackets.Hello(1, 1, "2.0.0", "fabric", "1.21.11", "ru_ru",
                        new ClientCapabilities("ok", 16384, List.of("h264", "av1"), 3)),
                new ServerboundPackets.ClockPing(42, 1_700_000_000_123L),
                new ServerboundPackets.OpenEditor(7, id),
                new ServerboundPackets.PerformAction(8, id, 5, new ScreenAction.Seek(90_000)),
                new ServerboundPackets.PerformAction(9, id, 5, new ScreenAction.PlaylistMove(3, 1)),
                new ServerboundPackets.PerformAction(10, id, 5, new ScreenAction.SetMedia(MediaRef.of("https://vk.com/video-1_2"))),
                new ServerboundPackets.ReportDuration(id, "https://example.com/a.mp4", 360_000),
                new ServerboundPackets.RequestShare(11, id, MediaRef.of("https://rutube.ru/video/0123456789abcdef0123456789abcdef/")),
                new ServerboundPackets.AnswerShare(UUID.randomUUID(), true),
                new ServerboundPackets.RequestResync());
    }

    static Stream<Packet> clientboundPackets() {
        ScreenState screen = sampleScreen();
        return Stream.of(
                new ClientboundPackets.Welcome(1, "2.0.0", EnumSet.of(ServerFeature.CREATE_SCREENS), 1080, 1_700_000_000_000L),
                new ClientboundPackets.ClockPong(42, 1_000, 2_000),
                new ClientboundPackets.ScreenSnapshot(true, List.of(screen, sampleScreen())),
                new ClientboundPackets.ScreenUpsert(screen),
                new ClientboundPackets.ScreenRemoved(screen.id()),
                new ClientboundPackets.TimelineUpdate(screen.id(), 9, screen.media(), screen.timeline()),
                new ClientboundPackets.EditorOpened(3, ResultCode.OK, Optional.of(new ClientboundPackets.EditorOpened.EditorView(
                        screen, Playlist.EMPTY.add(MediaRef.of("https://rutube.ru/video/0123456789abcdef0123456789abcdef/")),
                        Set.of(ActionKind.PLAY, ActionKind.SEEK, ActionKind.DELETE)))),
                ClientboundPackets.EditorOpened.denied(4, ResultCode.FORBIDDEN),
                new ClientboundPackets.ActionResult(5, ResultCode.CONFLICT, "collins.error.conflict"),
                new ClientboundPackets.PlaylistUpdate(screen.id(), 10, Playlist.EMPTY),
                new ClientboundPackets.ShareRequested(UUID.randomUUID(), "sawiq_", screen.id(), screen.name(), screen.media(), 99_000),
                new ClientboundPackets.ShareClosed(UUID.randomUUID()),
                new ClientboundPackets.Notice("collins.notice.created", List.of("Кинозал")));
    }

    @ParameterizedTest
    @MethodSource("serverboundPackets")
    void serverboundPacketsRoundTrip(Packet packet) {
        assertEquals(packet, PacketCodec.decodeServerbound(PacketCodec.encodeServerbound(packet)).orElseThrow());
    }

    @ParameterizedTest
    @MethodSource("clientboundPackets")
    void clientboundPacketsRoundTrip(Packet packet) {
        assertEquals(packet, PacketCodec.decodeClientbound(PacketCodec.encodeClientbound(packet)).orElseThrow());
    }

    @Test
    void unknownPacketIdsAreIgnored() {
        assertTrue(PacketCodec.decodeClientbound(new byte[] {0x7F, 1, 2, 3}).isEmpty());
    }

    @Test
    void appendedFieldsFromNewerPeersAreIgnored() {
        byte[] encoded = PacketCodec.encodeServerbound(new ServerboundPackets.ClockPing(1, 2));
        byte[] extended = java.util.Arrays.copyOf(encoded, encoded.length + 3);

        assertEquals(new ServerboundPackets.ClockPing(1, 2), PacketCodec.decodeServerbound(extended).orElseThrow());
    }

    @Test
    void packetsCannotBeSentInTheWrongDirection() {
        assertThrows(IllegalArgumentException.class,
                () -> PacketCodec.encodeServerbound(new ClientboundPackets.ScreenRemoved(ScreenId.random())));
    }

    @Test
    void truncatedPacketsAreRejected() {
        byte[] encoded = PacketCodec.encodeClientbound(new ClientboundPackets.ScreenUpsert(sampleScreen()));
        for (int length = 1; length < encoded.length; length++) {
            byte[] truncated = java.util.Arrays.copyOf(encoded, length);
            assertThrows(ProtocolException.class, () -> PacketCodec.decodeClientbound(truncated), "length " + length);
        }
    }

    @Test
    void randomGarbageNeverEscapesAsAnUnexpectedException() {
        Random random = new Random(1234);
        for (int i = 0; i < 20_000; i++) {
            byte[] garbage = new byte[random.nextInt(200)];
            random.nextBytes(garbage);
            if (garbage.length > 0) {
                garbage[0] = (byte) (1 + random.nextInt(10));
            }
            try {
                PacketCodec.decodeClientbound(garbage);
                PacketCodec.decodeServerbound(garbage);
            } catch (ProtocolException expected) {
                // Rejected cleanly.
            }
        }
    }

    @Test
    void oversizedServerboundPacketsAreRejectedBeforeParsing() {
        byte[] huge = new byte[40_000];
        huge[0] = 1;
        assertThrows(ProtocolException.class, () -> PacketCodec.decodeServerbound(huge));
    }

    @Test
    void encodingIsDeterministic() {
        ServerboundPackets.ClockPing ping = new ServerboundPackets.ClockPing(300, 123_456);
        assertArrayEquals(PacketCodec.encodeServerbound(ping), PacketCodec.encodeServerbound(ping));
    }
}
