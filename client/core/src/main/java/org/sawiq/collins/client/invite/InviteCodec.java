package org.sawiq.collins.client.invite;

import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;
import org.sawiq.collins.domain.media.MediaUrlPolicy;
import org.sawiq.collins.domain.screen.BlockPos;
import org.sawiq.collins.domain.screen.Facing;
import org.sawiq.collins.domain.screen.ScreenBounds;
import org.sawiq.collins.protocol.ProtocolException;
import org.sawiq.collins.protocol.wire.WireReader;
import org.sawiq.collins.protocol.wire.WireWriter;

/**
 * Turns invites into a short chat token {@code collins:v1:<base64url>} and back.
 *
 * <p>Chat messages are limited to 256 characters, so the token is a deflated binary record: the URL dominates
 * its size, and links from YouTube, VK or RuTube fit easily. Anything malformed parses to empty; a chat line
 * is untrusted input.
 */
public final class InviteCodec {

    public static final String PREFIX = "collins:v1:";
    /** Room left for the token after the human-readable part of the chat line. */
    public static final int MAX_TOKEN_LENGTH = 200;

    private static final Pattern TOKEN = Pattern.compile(Pattern.quote(PREFIX) + "([A-Za-z0-9_-]{8,400})");
    private static final int MAX_RAW_BYTES = 4096;
    private static final int MAX_DIMENSION = 128;

    private InviteCodec() {
    }

    /** The token, or empty when the invite does not fit in a chat message. */
    public static Optional<String> encode(Invite invite) {
        WireWriter out = new WireWriter(MAX_RAW_BYTES);
        out.writeVarLong(invite.inviteId());
        out.writeString(invite.url(), MediaUrlPolicy.MAX_URL_LENGTH);
        out.writeString(invite.dimension(), MAX_DIMENSION);
        BlockPos min = invite.bounds().min();
        BlockPos max = invite.bounds().max();
        out.writeSignedVarLong(min.x()).writeSignedVarLong(min.y()).writeSignedVarLong(min.z());
        out.writeVarInt(max.x() - min.x()).writeVarInt(max.y() - min.y()).writeVarInt(max.z() - min.z());
        out.writeVarInt(invite.bounds().facing().wireId());
        out.writeVarLong(invite.positionMs());
        out.writeBoolean(invite.paused());
        out.writeVarLong(invite.sentAtSeconds());
        String token = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(deflate(out.toByteArray()));
        return token.length() - PREFIX.length() <= MAX_TOKEN_LENGTH ? Optional.of(token) : Optional.empty();
    }

    /** Finds and decodes the first token in a chat line. */
    public static Optional<Invite> find(String chatLine) {
        Matcher matcher = TOKEN.matcher(chatLine);
        if (!matcher.find()) {
            return Optional.empty();
        }
        try {
            byte[] raw = inflate(Base64.getUrlDecoder().decode(matcher.group(1)));
            WireReader in = new WireReader(raw);
            long id = in.readVarLong();
            String url = in.readString(MediaUrlPolicy.MAX_URL_LENGTH);
            String dimension = in.readString(MAX_DIMENSION);
            BlockPos min = new BlockPos(coordinate(in), coordinate(in), coordinate(in));
            int dx = in.readBoundedVarInt(0, ScreenBounds.MAX_SIDE_BLOCKS);
            int dy = in.readBoundedVarInt(0, ScreenBounds.MAX_SIDE_BLOCKS);
            int dz = in.readBoundedVarInt(0, ScreenBounds.MAX_SIDE_BLOCKS);
            Facing facing = Facing.fromWireId(in.readBoundedVarInt(0, Facing.values().length - 1));
            long position = in.readNonNegativeVarLong();
            boolean paused = in.readBoolean();
            long sentAt = in.readNonNegativeVarLong();
            ScreenBounds bounds = ScreenBounds.of(min, new BlockPos(min.x() + dx, min.y() + dy, min.z() + dz), facing);
            return Optional.of(new Invite(id, url, dimension, bounds, position, paused, sentAt));
        } catch (ProtocolException | IllegalArgumentException | DataFormatException e) {
            return Optional.empty();
        }
    }

    private static int coordinate(WireReader in) {
        long value = in.readSignedVarLong();
        if (Math.abs(value) > 30_000_000) {
            throw new ProtocolException("coordinate out of world");
        }
        return (int) value;
    }

    private static byte[] deflate(byte[] input) {
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, true);
        try {
            deflater.setInput(input);
            deflater.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream(input.length);
            byte[] buffer = new byte[512];
            while (!deflater.finished()) {
                out.write(buffer, 0, deflater.deflate(buffer));
            }
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }

    /** Inflates with a hard output cap so a crafted token cannot expand into a memory bomb. */
    private static byte[] inflate(byte[] input) throws DataFormatException {
        Inflater inflater = new Inflater(true);
        try {
            inflater.setInput(input);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[512];
            while (!inflater.finished()) {
                int n = inflater.inflate(buffer);
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    break;
                }
                out.write(buffer, 0, n);
                if (out.size() > MAX_RAW_BYTES) {
                    throw new DataFormatException("invite too large");
                }
            }
            return out.toByteArray();
        } finally {
            inflater.end();
        }
    }
}
