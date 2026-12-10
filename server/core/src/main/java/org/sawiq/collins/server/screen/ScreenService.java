package org.sawiq.collins.server.screen;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.LongSupplier;
import org.sawiq.collins.domain.access.Actor;
import org.sawiq.collins.domain.access.Permission;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.playback.PlaybackMode;
import org.sawiq.collins.domain.playback.Playlist;
import org.sawiq.collins.domain.playback.Timeline;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.domain.screen.ScreenBounds;
import org.sawiq.collins.domain.screen.ScreenId;
import org.sawiq.collins.protocol.action.ActionKind;
import org.sawiq.collins.protocol.action.ScreenAction;
import org.sawiq.collins.protocol.packet.ResultCode;
import org.sawiq.collins.server.config.ServerRules;

/**
 * All screen use cases. Every change goes through here: commands, editor packets, playlist ticks.
 *
 * <p>State lives behind one lock; the screen set is small and changes are rare, so a single lock is simpler
 * and cheaper than anything finer. Listeners are notified after the lock is released so network code can
 * never deadlock against it.
 */
public final class ScreenService {

    /** Passed by commands and automation that act on the latest state instead of an editor's snapshot. */
    public static final long ANY_REVISION = -1;

    private static final long MAX_DURATION_MS = 7L * 24 * 60 * 60 * 1000;

    private final Object lock = new Object();
    private final ScreenRegistry registry = new ScreenRegistry();
    private final List<ScreenEventListener> listeners = new CopyOnWriteArrayList<>();
    private final LongSupplier clock;
    private volatile ServerRules rules;
    private volatile ActionApplier applier;
    /** Durations told by players who cannot control the screen, waiting for a second player to agree. */
    private final Map<ScreenId, List<DurationVote>> durationVotes = new HashMap<>();
    /** Screens whose duration came from such players; someone who controls the screen may still correct it. */
    private final Set<ScreenId> unconfirmedDurations = new HashSet<>();

    /** {@code trusted}: may control the screen anyway. {@code soleViewer}: nobody else around could agree. */
    public record DurationReporter(UUID player, boolean trusted, boolean soleViewer) {
        public static final DurationReporter TRUSTED = new DurationReporter(new UUID(0, 0), true, true);
    }

    private record DurationVote(UUID player, String mediaUrl, long durationMs) {
    }

    private static final int MAX_VOTES = 16;

    public ScreenService(ServerRules rules, LongSupplier clock) {
        this.clock = clock;
        updateRules(rules);
    }

    public void updateRules(ServerRules newRules) {
        this.rules = newRules;
        this.applier = new ActionApplier(newRules);
    }

    public ServerRules rules() {
        return rules;
    }

    public void addListener(ScreenEventListener listener) {
        listeners.add(listener);
    }

    public void load(Collection<Screen> screens) {
        synchronized (lock) {
            registry.replaceAll(screens);
        }
    }

    public List<Screen> all() {
        synchronized (lock) {
            return registry.all();
        }
    }

    public List<Screen> inDimension(String dimension) {
        synchronized (lock) {
            return registry.inDimension(dimension);
        }
    }

    public Optional<Screen> find(ScreenId id) {
        synchronized (lock) {
            return registry.get(id);
        }
    }

    public Optional<Screen> findByName(String name) {
        synchronized (lock) {
            return registry.byName(name);
        }
    }

    public Set<ActionKind> allowedActions(Actor actor, Screen screen) {
        return applier.allowedActions(actor, screen);
    }

    public ActionOutcome create(Actor actor, String name, String dimension, ScreenBounds bounds) {
        if (!actor.hasPermission(Permission.SCREEN_CREATE)) {
            return ActionOutcome.failure(ResultCode.FORBIDDEN, "collins.error.forbidden");
        }
        if (!Screen.isValidName(name)) {
            return ActionOutcome.failure(ResultCode.INVALID, "collins.error.bad_name");
        }
        if (!bounds.isWithinSizeLimit(rules.maxScreenSideBlocks())) {
            return ActionOutcome.failure(ResultCode.INVALID, "collins.error.too_big");
        }
        Screen created;
        synchronized (lock) {
            if (registry.isNameTaken(name)) {
                return ActionOutcome.failure(ResultCode.INVALID, "collins.error.name_taken");
            }
            boolean overlaps = registry.inDimension(dimension).stream().anyMatch(s -> s.bounds().intersects(bounds));
            if (overlaps) {
                return ActionOutcome.failure(ResultCode.INVALID, "collins.error.overlap");
            }
            boolean exempt = actor.isConsole() || actor.hasPermission(Permission.ADMIN_BYPASS);
            if (!exempt && registry.countOwnedBy(actor.id()) >= rules.maxScreensPerPlayer()) {
                return ActionOutcome.failure(ResultCode.FORBIDDEN, "collins.error.screen_limit");
            }
            created = Screen.create(name, actor.id(), dimension, bounds, clock.getAsLong());
            registry.put(created);
        }
        publish(List.of(new ScreenEvent.Upserted(created)));
        return ActionOutcome.applied(created);
    }

    /**
     * Applies an editor action.
     *
     * @param expectedRevision the revision the caller saw, or {@link #ANY_REVISION}
     */
    public ActionOutcome apply(Actor actor, ScreenId id, long expectedRevision, ScreenAction action) {
        List<ScreenEvent> events = new ArrayList<>(2);
        ActionOutcome outcome;
        synchronized (lock) {
            Optional<Screen> found = registry.get(id);
            if (found.isEmpty()) {
                return ActionOutcome.failure(ResultCode.NOT_FOUND, "collins.error.not_found");
            }
            Screen screen = found.get();
            if (expectedRevision != ANY_REVISION && expectedRevision != screen.revision()) {
                return ActionOutcome.conflict(screen);
            }
            outcome = switch (applier.apply(actor, screen, action, clock.getAsLong())) {
                case ActionApplier.Failed f -> ActionOutcome.failure(f.code(), f.messageKey());
                case ActionApplier.Deleted d -> {
                    registry.remove(id);
                    durationVotes.remove(id);
                    unconfirmedDurations.remove(id);
                    events.add(new ScreenEvent.Removed(screen));
                    yield ActionOutcome.removed();
                }
                case ActionApplier.Changed c -> {
                    if (action instanceof ScreenAction.Rename rename && isNameTakenByOther(rename.name(), id)) {
                        yield ActionOutcome.failure(ResultCode.INVALID, "collins.error.name_taken");
                    }
                    Screen next = c.screen().nextRevision();
                    registry.put(next);
                    events.addAll(eventsFor(next, c.event()));
                    yield ActionOutcome.applied(next);
                }
            };
        }
        publish(events);
        return outcome;
    }

    /** Records the media duration reported by the first client that opened it. */
    /** A duration from a source that is believed as it is: personal screens, tests, the console. */
    public void reportDuration(ScreenId id, String mediaUrl, long durationMs) {
        reportDuration(id, mediaUrl, durationMs, DurationReporter.TRUSTED);
    }

    /**
     * A duration a client measured. The duration decides when a video ends for everyone and the playlist moves
     * on, so a value from a player who cannot control the screen counts only once a second player reports about
     * the same, or when nobody else is around to report.
     */
    public void reportDuration(ScreenId id, String mediaUrl, long durationMs, DurationReporter reporter) {
        if (durationMs <= 0 || durationMs > MAX_DURATION_MS) {
            return;
        }
        Screen next;
        synchronized (lock) {
            Optional<Screen> found = registry.get(id);
            if (found.isEmpty() || !found.get().media().url().equals(mediaUrl)) {
                return;
            }
            Screen screen = found.get();
            OptionalLong accepted = acceptDuration(screen, mediaUrl, durationMs, reporter);
            if (accepted.isEmpty()) {
                return;
            }
            next = screen.withTimeline(screen.timeline().withDuration(accepted.getAsLong(), clock.getAsLong())).nextRevision();
            registry.put(next);
        }
        publish(List.of(new ScreenEvent.TimelineChanged(next)));
    }

    /** Decides under {@link #lock} whether a report sets the duration, and to what. */
    private OptionalLong acceptDuration(Screen screen, String mediaUrl, long durationMs, DurationReporter reporter) {
        ScreenId id = screen.id();
        if (screen.timeline().hasKnownDuration()) {
            boolean correction = reporter.trusted() && unconfirmedDurations.contains(id)
                    && !agrees(screen.timeline().durationMs(), durationMs);
            if (!correction) {
                return OptionalLong.empty();
            }
        }
        if (reporter.trusted()) {
            durationVotes.remove(id);
            unconfirmedDurations.remove(id);
            return OptionalLong.of(durationMs);
        }
        List<DurationVote> votes = durationVotes.computeIfAbsent(id, key -> new ArrayList<>());
        votes.removeIf(v -> v.player().equals(reporter.player()) || !v.mediaUrl().equals(mediaUrl));
        boolean seconded = votes.stream().anyMatch(v -> agrees(v.durationMs(), durationMs));
        if (!seconded && !reporter.soleViewer()) {
            if (votes.size() < MAX_VOTES) {
                votes.add(new DurationVote(reporter.player(), mediaUrl, durationMs));
            }
            return OptionalLong.empty();
        }
        durationVotes.remove(id);
        unconfirmedDurations.add(id);
        return OptionalLong.of(durationMs);
    }

    /** Two measurements of the same media differ by container rounding, not by more than a second or 2 %. */
    private static boolean agrees(long a, long b) {
        return Math.abs(a - b) <= Math.max(1_000, Math.max(a, b) / 50);
    }

    /**
     * Advances shared screens whose media finished: next playlist entry, or pause at the end. Call about once
     * per second; it does nothing for screens that are still playing.
     */
    public void tick() {
        long now = clock.getAsLong();
        List<ScreenEvent> events = new ArrayList<>();
        synchronized (lock) {
            for (Screen screen : registry.all()) {
                if (screen.mode() == PlaybackMode.LOCAL || !screen.timeline().isFinishedAt(now)) {
                    continue;
                }
                Screen next = afterFinished(screen, now).nextRevision();
                registry.put(next);
                events.addAll(eventsFor(next, next.playlist().equals(screen.playlist())
                        ? ActionApplier.EventKind.TIMELINE
                        : ActionApplier.EventKind.TIMELINE_AND_PLAYLIST));
            }
        }
        publish(events);
    }

    private Screen afterFinished(Screen screen, long now) {
        Playlist playlist = screen.playlist();
        if (playlist.autoAdvance() && playlist.currentIndex() >= 0) {
            Optional<Playlist> advanced = playlist.advance();
            if (advanced.isPresent()) {
                MediaRef media = advanced.get().current().orElseThrow();
                return screen.withPlaylist(advanced.get()).withMedia(media)
                        .withTimeline(screen.timeline().restart(now, false));
            }
        }
        Timeline ended = screen.timeline().seek(screen.timeline().durationMs(), now).pause(now);
        return screen.withTimeline(ended);
    }

    private boolean isNameTakenByOther(String name, ScreenId self) {
        return registry.byName(name).filter(other -> !other.id().equals(self)).isPresent();
    }

    private static List<ScreenEvent> eventsFor(Screen screen, ActionApplier.EventKind kind) {
        return switch (kind) {
            case UPSERT -> List.of(new ScreenEvent.Upserted(screen));
            case TIMELINE -> List.of(new ScreenEvent.TimelineChanged(screen));
            case PLAYLIST -> List.of(new ScreenEvent.PlaylistChanged(screen));
            case TIMELINE_AND_PLAYLIST -> List.of(new ScreenEvent.TimelineChanged(screen), new ScreenEvent.PlaylistChanged(screen));
        };
    }

    private void publish(List<ScreenEvent> events) {
        for (ScreenEvent event : events) {
            for (ScreenEventListener listener : listeners) {
                listener.onScreenEvent(event);
            }
        }
    }
}
