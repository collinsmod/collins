package org.sawiq.collins.server.screen;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.domain.screen.ScreenId;

/**
 * In-memory set of screens with a case-insensitive name index.
 *
 * <p>Not thread-safe on its own; {@link ScreenService} serializes all access.
 */
final class ScreenRegistry {

    private final Map<ScreenId, Screen> byId = new HashMap<>();
    private final Map<String, ScreenId> byName = new HashMap<>();

    void replaceAll(Collection<Screen> screens) {
        byId.clear();
        byName.clear();
        screens.forEach(this::put);
    }

    void put(Screen screen) {
        Screen previous = byId.put(screen.id(), screen);
        if (previous != null) {
            byName.remove(nameKey(previous.name()));
        }
        byName.put(nameKey(screen.name()), screen.id());
    }

    Optional<Screen> remove(ScreenId id) {
        Screen removed = byId.remove(id);
        if (removed != null) {
            byName.remove(nameKey(removed.name()));
        }
        return Optional.ofNullable(removed);
    }

    Optional<Screen> get(ScreenId id) {
        return Optional.ofNullable(byId.get(id));
    }

    Optional<Screen> byName(String name) {
        ScreenId id = byName.get(nameKey(name));
        return id == null ? Optional.empty() : get(id);
    }

    boolean isNameTaken(String name) {
        return byName.containsKey(nameKey(name));
    }

    List<Screen> all() {
        return List.copyOf(byId.values());
    }

    List<Screen> inDimension(String dimension) {
        List<Screen> result = new ArrayList<>();
        for (Screen screen : byId.values()) {
            if (screen.dimension().equals(dimension)) {
                result.add(screen);
            }
        }
        return result;
    }

    long countOwnedBy(java.util.UUID owner) {
        return byId.values().stream().filter(s -> s.owner().equals(owner)).count();
    }

    private static String nameKey(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
