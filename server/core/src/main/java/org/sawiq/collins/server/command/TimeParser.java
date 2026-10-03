package org.sawiq.collins.server.command;

import java.util.OptionalLong;

/** Parses {@code 90}, {@code 1:30} or {@code 1:02:30} into milliseconds. */
public final class TimeParser {

    private static final long MAX_SECONDS = 7L * 24 * 60 * 60;

    private TimeParser() {
    }

    public static OptionalLong parseMillis(String text) {
        String[] parts = text.strip().split(":", -1);
        if (parts.length == 0 || parts.length > 3) {
            return OptionalLong.empty();
        }
        long seconds = 0;
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 7 || !part.chars().allMatch(Character::isDigit)) {
                return OptionalLong.empty();
            }
            long value = Long.parseLong(part);
            if (i > 0 && value >= 60) {
                return OptionalLong.empty();
            }
            seconds = seconds * 60 + value;
        }
        return seconds > MAX_SECONDS ? OptionalLong.empty() : OptionalLong.of(seconds * 1000);
    }
}
