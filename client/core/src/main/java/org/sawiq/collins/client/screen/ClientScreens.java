package org.sawiq.collins.client.screen;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.playback.Timeline;
import org.sawiq.collins.domain.screen.ScreenId;
import org.sawiq.collins.protocol.model.ScreenState;

/**
 * This client's copy of the server screens in the current dimension.
 *
 * <p>Updates are applied only when their revision is newer than what is known, so a late packet can never roll
 * a screen back. A timeline update for an unknown screen means a missed upsert; the caller should request a
 * resync when {@link #applyTimeline} returns false.
 */
public final class ClientScreens {

    private final Map<ScreenId, ScreenState> screens = new ConcurrentHashMap<>();
    private final List<ScreenListener> listeners = new CopyOnWriteArrayList<>();

    public void addListener(ScreenListener listener) {
        listeners.add(listener);
    }

    public Collection<ScreenState> all() {
        return List.copyOf(screens.values());
    }

    public Optional<ScreenState> get(ScreenId id) {
        return Optional.ofNullable(screens.get(id));
    }

    public void applySnapshot(boolean replaceAll, List<ScreenState> batch) {
        if (replaceAll) {
            screens.clear();
            listeners.forEach(ScreenListener::onScreensReset);
        }
        batch.forEach(this::applyUpsert);
    }

    public void applyUpsert(ScreenState state) {
        ScreenState previous = screens.get(state.id());
        if (previous != null && previous.revision() >= state.revision()) {
            return;
        }
        screens.put(state.id(), state);
        listeners.forEach(l -> l.onScreenChanged(previous, state));
    }

    /** @return false when the screen is unknown, which means an earlier update was missed */
    public boolean applyTimeline(ScreenId id, long revision, MediaRef media, Timeline timeline) {
        ScreenState previous = screens.get(id);
        if (previous == null) {
            return false;
        }
        if (previous.revision() >= revision) {
            return true;
        }
        ScreenState current = previous.withTimeline(revision, timeline, media);
        screens.put(id, current);
        listeners.forEach(l -> l.onScreenChanged(previous, current));
        return true;
    }

    public void remove(ScreenId id) {
        if (screens.remove(id) != null) {
            listeners.forEach(l -> l.onScreenRemoved(id));
        }
    }

    public void clear() {
        screens.clear();
        listeners.forEach(ScreenListener::onScreensReset);
    }
}
