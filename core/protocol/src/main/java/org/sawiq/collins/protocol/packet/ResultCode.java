package org.sawiq.collins.protocol.packet;

/** Outcome of an editor request. Wire ids are explicit and append-only. */
public enum ResultCode {
    OK(0),
    CONFLICT(1),
    FORBIDDEN(2),
    NOT_FOUND(3),
    INVALID(4),
    RATE_LIMITED(5),
    UNSUPPORTED(6),
    TOO_FAR(7);

    private final int wireId;

    ResultCode(int wireId) {
        this.wireId = wireId;
    }

    public int wireId() {
        return wireId;
    }

    public static ResultCode fromWireId(int wireId) {
        for (ResultCode code : values()) {
            if (code.wireId == wireId) {
                return code;
            }
        }
        return UNSUPPORTED;
    }
}
