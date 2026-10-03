package org.sawiq.collins.protocol.model;

import java.util.ArrayList;
import java.util.List;
import org.sawiq.collins.protocol.wire.WireReader;
import org.sawiq.collins.protocol.wire.WireWriter;

/**
 * What a client can do, sent once in its hello. The server uses it for diagnostics and to cap quality; it
 * never trusts it for permissions.
 *
 * @param nativeStatus      {@code "ok"} or a short reason why the native media engine is unavailable
 * @param hardwareCodecs    codec names the GPU decodes, for example {@code h264}, {@code av1}
 * @param activeSessionLimit how many screens this client will decode at once
 */
public record ClientCapabilities(String nativeStatus, int maxTextureSize, List<String> hardwareCodecs, int activeSessionLimit) {

    private static final int MAX_CODECS = 16;
    private static final int MAX_TOKEN = 64;

    public ClientCapabilities {
        hardwareCodecs = List.copyOf(hardwareCodecs);
    }

    public boolean isNativeAvailable() {
        return "ok".equals(nativeStatus);
    }

    public void write(WireWriter out) {
        out.writeString(nativeStatus, MAX_TOKEN);
        out.writeVarInt(maxTextureSize);
        out.writeVarInt(hardwareCodecs.size());
        for (String codec : hardwareCodecs) {
            out.writeString(codec, MAX_TOKEN);
        }
        out.writeVarInt(activeSessionLimit);
    }

    public static ClientCapabilities read(WireReader in) {
        String status = in.readString(MAX_TOKEN);
        int maxTexture = in.readBoundedVarInt(0, 65_536);
        int codecCount = in.readBoundedVarInt(0, MAX_CODECS);
        List<String> codecs = new ArrayList<>(codecCount);
        for (int i = 0; i < codecCount; i++) {
            codecs.add(in.readString(MAX_TOKEN));
        }
        int sessions = in.readBoundedVarInt(0, 64);
        return new ClientCapabilities(status, maxTexture, codecs, sessions);
    }
}
