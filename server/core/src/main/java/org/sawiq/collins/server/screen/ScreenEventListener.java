package org.sawiq.collins.server.screen;

/** Receives screen changes after they were committed. Called outside the service lock. */
@FunctionalInterface
public interface ScreenEventListener {

    void onScreenEvent(ScreenEvent event);
}
