package org.sawiq.collins.domain.playback;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.sawiq.collins.domain.media.MediaRef;

/**
 * Ordered queue of media for one screen.
 *
 * @param currentIndex index of the entry on screen, or {@code -1} when the playlist is not driving playback
 * @param loop         start over after the last entry
 * @param autoAdvance  move to the next entry when the current one ends
 */
public record Playlist(List<MediaRef> entries, int currentIndex, boolean loop, boolean autoAdvance) {

    public static final int MAX_ENTRIES = 200;
    public static final Playlist EMPTY = new Playlist(List.of(), -1, false, true);

    public Playlist {
        entries = List.copyOf(entries);
        if (entries.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("Playlist is limited to " + MAX_ENTRIES + " entries");
        }
        if (currentIndex < -1 || currentIndex >= entries.size()) {
            throw new IllegalArgumentException("currentIndex " + currentIndex + " out of " + entries.size());
        }
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    public boolean isFull() {
        return entries.size() >= MAX_ENTRIES;
    }

    public Optional<MediaRef> current() {
        return currentIndex < 0 ? Optional.empty() : Optional.of(entries.get(currentIndex));
    }

    public Playlist add(MediaRef media) {
        if (isFull()) {
            throw new IllegalStateException("Playlist is full");
        }
        List<MediaRef> next = new ArrayList<>(entries);
        next.add(media);
        return new Playlist(next, currentIndex, loop, autoAdvance);
    }

    public Playlist remove(int index) {
        checkIndex(index);
        List<MediaRef> next = new ArrayList<>(entries);
        next.remove(index);
        int nextCurrent = currentIndex;
        if (index < currentIndex) {
            nextCurrent--;
        } else if (index == currentIndex) {
            nextCurrent = -1;
        }
        return new Playlist(next, nextCurrent, loop, autoAdvance);
    }

    public Playlist move(int from, int to) {
        checkIndex(from);
        checkIndex(to);
        List<MediaRef> next = new ArrayList<>(entries);
        next.add(to, next.remove(from));
        int nextCurrent = currentIndex;
        if (currentIndex == from) {
            nextCurrent = to;
        } else if (currentIndex >= 0 && from < currentIndex && to >= currentIndex) {
            nextCurrent--;
        } else if (currentIndex >= 0 && from > currentIndex && to <= currentIndex) {
            nextCurrent++;
        }
        return new Playlist(next, nextCurrent, loop, autoAdvance);
    }

    public Playlist jumpTo(int index) {
        checkIndex(index);
        return new Playlist(entries, index, loop, autoAdvance);
    }

    public Playlist clear() {
        return new Playlist(List.of(), -1, loop, autoAdvance);
    }

    public Playlist detach() {
        return new Playlist(entries, -1, loop, autoAdvance);
    }

    public Playlist withLoop(boolean newLoop) {
        return new Playlist(entries, currentIndex, newLoop, autoAdvance);
    }

    public Playlist withAutoAdvance(boolean newAutoAdvance) {
        return new Playlist(entries, currentIndex, loop, newAutoAdvance);
    }

    /** The playlist positioned on the following entry, or empty when it has run out and does not loop. */
    public Optional<Playlist> advance() {
        if (entries.isEmpty()) {
            return Optional.empty();
        }
        int next = currentIndex + 1;
        if (next >= entries.size()) {
            if (!loop) {
                return Optional.empty();
            }
            next = 0;
        }
        return Optional.of(new Playlist(entries, next, loop, autoAdvance));
    }

    private void checkIndex(int index) {
        if (index < 0 || index >= entries.size()) {
            throw new IndexOutOfBoundsException("Playlist index " + index + " out of " + entries.size());
        }
    }
}
