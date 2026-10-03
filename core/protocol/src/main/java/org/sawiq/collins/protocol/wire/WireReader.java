package org.sawiq.collins.protocol.wire;

import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.util.UUID;
import org.sawiq.collins.protocol.ProtocolException;

/**
 * Bounds-checked decoder for untrusted bytes. Every read validates against the remaining input and the
 * caller's limits, so a malicious packet can at worst be rejected.
 */
public final class WireReader {

    private final byte[] data;
    private int position;

    public WireReader(byte[] data) {
        this.data = data;
    }

    public boolean hasRemaining() {
        return position < data.length;
    }

    public int remaining() {
        return data.length - position;
    }

    public int readByte() {
        if (position >= data.length) {
            throw new ProtocolException("Unexpected end of packet");
        }
        return data[position++] & 0xFF;
    }

    public boolean readBoolean() {
        int value = readByte();
        if (value > 1) {
            throw new ProtocolException("Invalid boolean " + value);
        }
        return value == 1;
    }

    public int readVarInt() {
        int result = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            int b = readByte();
            result |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return result;
            }
        }
        throw new ProtocolException("VarInt too long");
    }

    public long readVarLong() {
        long result = 0;
        for (int shift = 0; shift < 70; shift += 7) {
            int b = readByte();
            result |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return result;
            }
        }
        throw new ProtocolException("VarLong too long");
    }

    public long readSignedVarLong() {
        long raw = readVarLong();
        return (raw >>> 1) ^ -(raw & 1);
    }

    /** A varint that must lie in {@code [min, max]}; used for indices, sizes and counts. */
    public int readBoundedVarInt(int min, int max) {
        int value = readVarInt();
        if (value < min || value > max) {
            throw new ProtocolException("Value " + value + " outside [" + min + ", " + max + "]");
        }
        return value;
    }

    /** A non-negative varlong; negative values never appear in valid packets. */
    public long readNonNegativeVarLong() {
        long value = readVarLong();
        if (value < 0) {
            throw new ProtocolException("Negative value " + value);
        }
        return value;
    }

    public float readFloat() {
        int bits = (readByte() << 24) | (readByte() << 16) | (readByte() << 8) | readByte();
        float value = Float.intBitsToFloat(bits);
        if (!Float.isFinite(value)) {
            throw new ProtocolException("Non-finite float");
        }
        return value;
    }

    public long readLong() {
        long value = 0;
        for (int i = 0; i < 8; i++) {
            value = (value << 8) | readByte();
        }
        return value;
    }

    public UUID readUuid() {
        return new UUID(readLong(), readLong());
    }

    public String readString(int maxChars) {
        int byteLength = readBoundedVarInt(0, Math.min(remaining(), maxChars * 3));
        ByteBuffer slice = ByteBuffer.wrap(data, position, byteLength);
        position += byteLength;
        String value;
        try {
            value = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(slice)
                    .toString();
        } catch (CharacterCodingException e) {
            throw new ProtocolException("Malformed UTF-8", e);
        }
        if (value.length() > maxChars) {
            throw new ProtocolException("String of " + value.length() + " chars exceeds limit " + maxChars);
        }
        return value;
    }
}
