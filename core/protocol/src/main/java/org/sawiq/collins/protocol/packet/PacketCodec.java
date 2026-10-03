package org.sawiq.collins.protocol.packet;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.sawiq.collins.protocol.ProtocolException;
import org.sawiq.collins.protocol.ProtocolVersion;
import org.sawiq.collins.protocol.packet.clientbound.ClientboundPackets;
import org.sawiq.collins.protocol.packet.serverbound.ServerboundPackets;
import org.sawiq.collins.protocol.wire.WireReader;
import org.sawiq.collins.protocol.wire.WireWriter;

/**
 * Frames packets as {@code [varint id][body]} on the single Collins channel.
 *
 * <p>Ids are explicit, never reused, and separate per direction. Unknown ids decode to empty so an older peer
 * ignores messages it does not understand instead of failing. Trailing bytes after a known body are ignored
 * for the same reason: newer peers may append fields.
 */
public final class PacketCodec {

    private static final Direction SERVERBOUND = new Direction(ProtocolVersion.MAX_SERVERBOUND_BYTES);
    private static final Direction CLIENTBOUND = new Direction(ProtocolVersion.MAX_CLIENTBOUND_BYTES);

    /** Id tables for one direction; a packet class is only encodable in the direction it was registered for. */
    private record Direction(int maxBytes, Map<Class<? extends Packet>, Integer> ids,
                             Map<Integer, Function<WireReader, ? extends Packet>> readers) {
        Direction(int maxBytes) {
            this(maxBytes, new HashMap<>(), new HashMap<>());
        }
    }

    static {
        serverbound(1, ServerboundPackets.Hello.class, ServerboundPackets.Hello::read);
        serverbound(2, ServerboundPackets.ClockPing.class, ServerboundPackets.ClockPing::read);
        serverbound(3, ServerboundPackets.OpenEditor.class, ServerboundPackets.OpenEditor::read);
        serverbound(4, ServerboundPackets.PerformAction.class, ServerboundPackets.PerformAction::read);
        serverbound(5, ServerboundPackets.ReportDuration.class, ServerboundPackets.ReportDuration::read);
        serverbound(6, ServerboundPackets.RequestResync.class, ServerboundPackets.RequestResync::read);
        serverbound(7, ServerboundPackets.RequestShare.class, ServerboundPackets.RequestShare::read);
        serverbound(8, ServerboundPackets.AnswerShare.class, ServerboundPackets.AnswerShare::read);

        clientbound(1, ClientboundPackets.Welcome.class, ClientboundPackets.Welcome::read);
        clientbound(2, ClientboundPackets.ClockPong.class, ClientboundPackets.ClockPong::read);
        clientbound(3, ClientboundPackets.ScreenSnapshot.class, ClientboundPackets.ScreenSnapshot::read);
        clientbound(4, ClientboundPackets.ScreenUpsert.class, ClientboundPackets.ScreenUpsert::read);
        clientbound(5, ClientboundPackets.ScreenRemoved.class, ClientboundPackets.ScreenRemoved::read);
        clientbound(6, ClientboundPackets.TimelineUpdate.class, ClientboundPackets.TimelineUpdate::read);
        clientbound(7, ClientboundPackets.EditorOpened.class, ClientboundPackets.EditorOpened::read);
        clientbound(8, ClientboundPackets.ActionResult.class, ClientboundPackets.ActionResult::read);
        clientbound(9, ClientboundPackets.PlaylistUpdate.class, ClientboundPackets.PlaylistUpdate::read);
        clientbound(10, ClientboundPackets.Notice.class, ClientboundPackets.Notice::read);
        clientbound(11, ClientboundPackets.ShareRequested.class, ClientboundPackets.ShareRequested::read);
        clientbound(12, ClientboundPackets.ShareClosed.class, ClientboundPackets.ShareClosed::read);
    }

    private PacketCodec() {
    }

    private static <T extends Packet> void serverbound(int id, Class<T> type, Function<WireReader, T> reader) {
        register(SERVERBOUND, id, type, reader);
    }

    private static <T extends Packet> void clientbound(int id, Class<T> type, Function<WireReader, T> reader) {
        register(CLIENTBOUND, id, type, reader);
    }

    private static <T extends Packet> void register(Direction direction, int id, Class<T> type, Function<WireReader, T> reader) {
        if (direction.readers().putIfAbsent(id, reader) != null || direction.ids().putIfAbsent(type, id) != null) {
            throw new IllegalStateException("Duplicate packet registration " + id + " / " + type.getName());
        }
    }

    public static byte[] encodeServerbound(Packet packet) {
        return encode(packet, SERVERBOUND);
    }

    public static byte[] encodeClientbound(Packet packet) {
        return encode(packet, CLIENTBOUND);
    }

    public static Optional<Packet> decodeServerbound(byte[] bytes) {
        return decode(bytes, SERVERBOUND);
    }

    public static Optional<Packet> decodeClientbound(byte[] bytes) {
        return decode(bytes, CLIENTBOUND);
    }

    private static byte[] encode(Packet packet, Direction direction) {
        Integer id = direction.ids().get(packet.getClass());
        if (id == null) {
            throw new IllegalArgumentException("Packet " + packet.getClass().getName() + " is not registered for this direction");
        }
        WireWriter out = new WireWriter(direction.maxBytes());
        out.writeVarInt(id);
        packet.write(out);
        return out.toByteArray();
    }

    private static Optional<Packet> decode(byte[] bytes, Direction direction) {
        if (bytes.length > direction.maxBytes()) {
            throw new ProtocolException("Packet of " + bytes.length + " bytes exceeds " + direction.maxBytes());
        }
        WireReader in = new WireReader(bytes);
        Function<WireReader, ? extends Packet> reader = direction.readers().get(in.readVarInt());
        if (reader == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(reader.apply(in));
        } catch (IllegalArgumentException | IllegalStateException | IndexOutOfBoundsException e) {
            throw new ProtocolException("Invalid packet body", e);
        }
    }
}
