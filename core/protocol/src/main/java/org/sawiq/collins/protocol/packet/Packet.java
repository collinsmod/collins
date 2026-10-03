package org.sawiq.collins.protocol.packet;

import org.sawiq.collins.protocol.wire.WireWriter;

/** A Collins message. Each packet type knows its own body encoding; framing lives in {@link PacketCodec}. */
public interface Packet {

    void write(WireWriter out);
}
