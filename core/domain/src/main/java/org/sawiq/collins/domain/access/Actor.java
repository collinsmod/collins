package org.sawiq.collins.domain.access;

import java.util.UUID;

/** Whoever asks the server to change something: a player or the console. */
public interface Actor {

    /** Owner id recorded for screens created by the console or automation. */
    UUID CONSOLE_ID = new UUID(0L, 0L);

    UUID id();

    String name();

    boolean hasPermission(Permission permission);

    default boolean isConsole() {
        return CONSOLE_ID.equals(id());
    }
}
