package org.sawiq.collins.domain.screen;

import java.util.Objects;
import java.util.UUID;

/** Stable identity of a screen; names can change, ids never do. */
public record ScreenId(UUID value) {

    public ScreenId {
        Objects.requireNonNull(value, "value");
    }

    public static ScreenId random() {
        return new ScreenId(UUID.randomUUID());
    }

    public static ScreenId parse(String text) {
        return new ScreenId(UUID.fromString(text));
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
