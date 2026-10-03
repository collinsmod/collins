package org.sawiq.collins.server.screen;

import java.util.Optional;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.protocol.packet.ResultCode;

/**
 * Result of a requested change.
 *
 * @param messageKey translation key for a failure, empty on success
 * @param screen     the screen after the change, or its current state for a conflict, when one exists
 */
public record ActionOutcome(ResultCode code, String messageKey, Optional<Screen> screen) {

    static ActionOutcome applied(Screen screen) {
        return new ActionOutcome(ResultCode.OK, "", Optional.of(screen));
    }

    static ActionOutcome removed() {
        return new ActionOutcome(ResultCode.OK, "", Optional.empty());
    }

    static ActionOutcome conflict(Screen current) {
        return new ActionOutcome(ResultCode.CONFLICT, "collins.error.conflict", Optional.of(current));
    }

    static ActionOutcome failure(ResultCode code, String messageKey) {
        return new ActionOutcome(code, messageKey, Optional.empty());
    }

    public boolean isSuccess() {
        return code == ResultCode.OK;
    }
}
