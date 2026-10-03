package org.sawiq.collins.server.screen;

import org.sawiq.collins.domain.screen.Screen;

/** Something viewers need to hear about. The network layer turns each event into the smallest packet. */
public sealed interface ScreenEvent {

    Screen screen();

    /** Created, renamed, moved between modes, settings changed: everything but timeline and playlist. */
    record Upserted(Screen screen) implements ScreenEvent {
    }

    /** Media or timeline changed; viewers get a lightweight timeline update. */
    record TimelineChanged(Screen screen) implements ScreenEvent {
    }

    /** Playlist entries changed; only open editors need the entries, viewers get an upsert for the counters. */
    record PlaylistChanged(Screen screen) implements ScreenEvent {
    }

    /** {@code screen} is the last state before removal. */
    record Removed(Screen screen) implements ScreenEvent {
    }
}
