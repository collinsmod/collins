package org.sawiq.collins.protocol.packet.serverbound;

import org.sawiq.collins.domain.screen.ScreenId;
import org.sawiq.collins.protocol.action.ScreenAction;
import org.sawiq.collins.protocol.action.ScreenActionCodec;
import org.sawiq.collins.protocol.model.ClientCapabilities;
import org.sawiq.collins.protocol.model.ModelCodecs;
import org.sawiq.collins.protocol.packet.Packet;
import org.sawiq.collins.protocol.wire.WireReader;
import org.sawiq.collins.protocol.wire.WireWriter;

/** Client-to-server messages. Bodies only; ids are assigned in {@link org.sawiq.collins.protocol.packet.PacketCodec}. */
public final class ServerboundPackets {

    private static final int MAX_SHORT_TEXT = 64;

    private ServerboundPackets() {
    }

    /** First message after joining; the server answers with a welcome or stays silent for unsupported versions. */
    public record Hello(int protocolMin, int protocolMax, String modVersion, String loader, String minecraftVersion,
                        String locale, ClientCapabilities capabilities) implements Packet {

        public void write(WireWriter out) {
            out.writeVarInt(protocolMin).writeVarInt(protocolMax);
            out.writeString(modVersion, MAX_SHORT_TEXT).writeString(loader, MAX_SHORT_TEXT);
            out.writeString(minecraftVersion, MAX_SHORT_TEXT).writeString(locale, MAX_SHORT_TEXT);
            capabilities.write(out);
        }

        public static Hello read(WireReader in) {
            return new Hello(in.readVarInt(), in.readVarInt(), in.readString(MAX_SHORT_TEXT), in.readString(MAX_SHORT_TEXT),
                    in.readString(MAX_SHORT_TEXT), in.readString(MAX_SHORT_TEXT), ClientCapabilities.read(in));
        }
    }

    /** Clock probe; the server echoes {@code clientTimeMs} with its own time. */
    public record ClockPing(int nonce, long clientTimeMs) implements Packet {

        public void write(WireWriter out) {
            out.writeVarInt(nonce).writeVarLong(clientTimeMs);
        }

        public static ClockPing read(WireReader in) {
            return new ClockPing(in.readVarInt(), in.readNonNegativeVarLong());
        }
    }

    public record OpenEditor(int requestId, ScreenId screen) implements Packet {

        public void write(WireWriter out) {
            out.writeVarInt(requestId);
            ModelCodecs.writeScreenId(out, screen);
        }

        public static OpenEditor read(WireReader in) {
            return new OpenEditor(in.readVarInt(), ModelCodecs.readScreenId(in));
        }
    }

    /**
     * @param expectedRevision revision the editor saw; the server rejects the action with a conflict if the
     *                         screen changed meanwhile
     */
    public record PerformAction(int requestId, ScreenId screen, long expectedRevision, ScreenAction action) implements Packet {

        public void write(WireWriter out) {
            out.writeVarInt(requestId);
            ModelCodecs.writeScreenId(out, screen);
            out.writeVarLong(expectedRevision);
            ScreenActionCodec.write(out, action);
        }

        public static PerformAction read(WireReader in) {
            return new PerformAction(in.readVarInt(), ModelCodecs.readScreenId(in), in.readNonNegativeVarLong(),
                    ScreenActionCodec.read(in));
        }
    }

    /**
     * The first client to open media tells the server how long it is. The URL ties the report to the media it
     * measured, so a late report for media that was replaced meanwhile is ignored.
     */
    public record ReportDuration(ScreenId screen, String mediaUrl, long durationMs) implements Packet {

        public void write(WireWriter out) {
            ModelCodecs.writeScreenId(out, screen);
            out.writeString(mediaUrl, org.sawiq.collins.domain.media.MediaUrlPolicy.MAX_URL_LENGTH).writeVarLong(durationMs);
        }

        public static ReportDuration read(WireReader in) {
            return new ReportDuration(ModelCodecs.readScreenId(in),
                    in.readString(org.sawiq.collins.domain.media.MediaUrlPolicy.MAX_URL_LENGTH), in.readNonNegativeVarLong());
        }
    }

    /** A player without edit rights asks someone with approval rights to show {@code media} on a screen. */
    public record RequestShare(int requestId, ScreenId screen, org.sawiq.collins.domain.media.MediaRef media) implements Packet {

        public void write(WireWriter out) {
            out.writeVarInt(requestId);
            ModelCodecs.writeScreenId(out, screen);
            ModelCodecs.writeMedia(out, media);
        }

        public static RequestShare read(WireReader in) {
            return new RequestShare(in.readVarInt(), ModelCodecs.readScreenId(in), ModelCodecs.readMedia(in));
        }
    }

    /** An approver's decision on a pending share request. */
    public record AnswerShare(java.util.UUID shareId, boolean approve) implements Packet {

        public void write(WireWriter out) {
            out.writeUuid(shareId).writeBoolean(approve);
        }

        public static AnswerShare read(WireReader in) {
            return new AnswerShare(in.readUuid(), in.readBoolean());
        }
    }

    /** Asks for a fresh snapshot after the client detected a gap in revisions. */
    public record RequestResync() implements Packet {

        public void write(WireWriter out) {
            // No body.
        }

        public static RequestResync read(WireReader in) {
            return new RequestResync();
        }
    }
}
