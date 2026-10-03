package org.sawiq.collins.protocol;

/** A packet violated the wire format or one of its limits. The connection drops the packet, never the game. */
public final class ProtocolException extends RuntimeException {

    public ProtocolException(String message) {
        super(message);
    }

    public ProtocolException(String message, Throwable cause) {
        super(message, cause);
    }
}
