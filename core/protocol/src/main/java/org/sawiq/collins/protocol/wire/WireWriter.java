package org.sawiq.collins.protocol.wire;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import org.sawiq.collins.protocol.ProtocolException;

/** Append-only encoder with a hard size limit; exceeding it fails before anything is sent. */
public final class WireWriter {

    private final int maxBytes;
    private byte[] buffer;
    private int size;

    public WireWriter(int maxBytes) {
        this.maxBytes = maxBytes;
        this.buffer = new byte[Math.min(256, maxBytes)];
    }

    public byte[] toByteArray() {
        return Arrays.copyOf(buffer, size);
    }

    public int size() {
        return size;
    }

    public WireWriter writeByte(int value) {
        ensure(1);
        buffer[size++] = (byte) value;
        return this;
    }

    public WireWriter writeBoolean(boolean value) {
        return writeByte(value ? 1 : 0);
    }

    public WireWriter writeVarInt(int value) {
        int remaining = value;
        while ((remaining & ~0x7F) != 0) {
            writeByte((remaining & 0x7F) | 0x80);
            remaining >>>= 7;
        }
        return writeByte(remaining);
    }

    public WireWriter writeVarLong(long value) {
        long remaining = value;
        while ((remaining & ~0x7FL) != 0) {
            writeByte((int) ((remaining & 0x7F) | 0x80));
            remaining >>>= 7;
        }
        return writeByte((int) remaining);
    }

    /** Zig-zag encoded so small negative numbers stay small. */
    public WireWriter writeSignedVarLong(long value) {
        return writeVarLong((value << 1) ^ (value >> 63));
    }

    public WireWriter writeFloat(float value) {
        int bits = Float.floatToIntBits(value);
        ensure(4);
        buffer[size++] = (byte) (bits >>> 24);
        buffer[size++] = (byte) (bits >>> 16);
        buffer[size++] = (byte) (bits >>> 8);
        buffer[size++] = (byte) bits;
        return this;
    }

    public WireWriter writeLong(long value) {
        ensure(8);
        for (int shift = 56; shift >= 0; shift -= 8) {
            buffer[size++] = (byte) (value >>> shift);
        }
        return this;
    }

    public WireWriter writeUuid(UUID value) {
        writeLong(value.getMostSignificantBits());
        return writeLong(value.getLeastSignificantBits());
    }

    /** UTF-8 with a varint byte-length prefix; {@code maxChars} mirrors the reader's limit. */
    public WireWriter writeString(String value, int maxChars) {
        if (value.length() > maxChars) {
            throw new ProtocolException("String of " + value.length() + " chars exceeds limit " + maxChars);
        }
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        writeVarInt(bytes.length);
        ensure(bytes.length);
        System.arraycopy(bytes, 0, buffer, size, bytes.length);
        size += bytes.length;
        return this;
    }

    private void ensure(int extra) {
        int needed = size + extra;
        if (needed > maxBytes) {
            throw new ProtocolException("Packet exceeds " + maxBytes + " bytes");
        }
        if (needed > buffer.length) {
            buffer = Arrays.copyOf(buffer, Math.min(maxBytes, Math.max(needed, buffer.length * 2)));
        }
    }
}
