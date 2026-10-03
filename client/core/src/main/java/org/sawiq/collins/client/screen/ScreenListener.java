package org.sawiq.collins.client.screen;

import org.sawiq.collins.domain.screen.ScreenId;
import org.sawiq.collins.protocol.model.ScreenState;

/** Notified on the thread that applied the change (the client's network/game thread). */
public interface ScreenListener {

    void onScreenChanged(ScreenState previous, ScreenState current);

    void onScreenRemoved(ScreenId id);

    /** Everything known so far was replaced, for example after joining or switching dimension. */
    void onScreensReset();
}
