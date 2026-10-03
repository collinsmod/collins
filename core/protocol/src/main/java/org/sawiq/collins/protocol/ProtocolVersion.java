package org.sawiq.collins.protocol;

/** Protocol constants shared by every client and server build. */
public final class ProtocolVersion {

    /** Version this build speaks. Bump on any change an older peer could misread. */
    public static final int CURRENT = 1;

    /** Oldest version this build still accepts. */
    public static final int MIN_SUPPORTED = 1;

    /** Plugin-message / custom-payload channel, identical on every platform. */
    public static final String CHANNEL_NAMESPACE = "collins";
    public static final String CHANNEL_PATH = "main";
    public static final String CHANNEL = CHANNEL_NAMESPACE + ":" + CHANNEL_PATH;

    /** Hard cap for server-to-client packets; matches the vanilla custom payload limit. */
    public static final int MAX_CLIENTBOUND_BYTES = 1024 * 1024;

    /** Hard cap for client-to-server packets; vanilla rejects larger serverbound custom payloads anyway. */
    public static final int MAX_SERVERBOUND_BYTES = 32 * 1024 - 1;

    private ProtocolVersion() {
    }

    /** Highest version both sides understand, or {@code -1} when the ranges do not overlap. */
    public static int negotiate(int peerMin, int peerMax) {
        int high = Math.min(CURRENT, peerMax);
        int low = Math.max(MIN_SUPPORTED, peerMin);
        return high >= low ? high : -1;
    }
}
