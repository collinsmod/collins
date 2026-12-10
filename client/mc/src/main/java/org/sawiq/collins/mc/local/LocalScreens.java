package org.sawiq.collins.mc.local;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.sawiq.collins.client.screen.ScreenListener;
import org.sawiq.collins.domain.access.Actor;
import org.sawiq.collins.domain.access.Permission;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.domain.screen.ScreenBounds;
import org.sawiq.collins.domain.screen.ScreenId;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.protocol.action.ScreenAction;
import org.sawiq.collins.protocol.model.ScreenState;
import org.sawiq.collins.server.config.ServerRules;
import org.sawiq.collins.server.platform.ServerLog;
import org.sawiq.collins.server.screen.ActionOutcome;
import org.sawiq.collins.server.screen.ScreenEvent;
import org.sawiq.collins.server.screen.ScreenService;
import org.sawiq.collins.server.storage.CoalescingSaver;
import org.sawiq.collins.server.storage.JsonScreenRepository;

/**
 * Personal screens only this player sees, stored per server or world on the player's machine.
 *
 * <p>Runs the same {@link ScreenService} the server uses, with the player as the only actor, so validation,
 * playlists and timelines behave exactly like on a Collins server.
 */
public final class LocalScreens implements AutoCloseable {

    /**
     * Personal screens may be larger and more numerous than server defaults; there is nobody to protect. They may
     * also show files from this computer, since nobody else ever sees them.
     */
    private static final ServerRules RULES =
            new ServerRules(false, List.of(), ScreenBounds.MAX_SIDE_BLOCKS, 32, 0, 512, 1000, true);

    private final ScreenService service = new ScreenService(RULES, System::currentTimeMillis);
    private final CoalescingSaver saver;
    private final Actor owner;

    public LocalScreens(Path file, UUID playerId, String playerName, ScreenListener sink) {
        JsonScreenRepository repository = new JsonScreenRepository(file);
        try {
            service.load(repository.loadAll());
        } catch (IOException e) {
            CollinsClient.LOG.warn("Personal screens could not be read from {}; starting without them", file, e);
            try {
                CollinsClient.LOG.warn("Kept the unreadable file as {}", repository.setAside());
            } catch (IOException moveFailed) {
                CollinsClient.LOG.warn("Could not move {} aside; it will be overwritten", file, moveFailed);
            }
        }
        this.owner = new Owner(playerId, playerName);
        this.saver = new CoalescingSaver(repository, service::all, new Log(), 500);
        service.addListener(event -> {
            saver.markDirty();
            if (event instanceof ScreenEvent.Removed removed) {
                sink.onScreenRemoved(removed.screen().id());
            } else {
                sink.onScreenChanged(null, ScreenState.of(event.screen()));
            }
        });
        for (Screen screen : service.all()) {
            sink.onScreenChanged(null, ScreenState.of(screen));
        }
    }

    public Actor owner() {
        return owner;
    }

    public List<Screen> all() {
        return service.all();
    }

    public Optional<Screen> find(ScreenId id) {
        return service.find(id);
    }

    public Optional<Screen> findByName(String name) {
        return service.findByName(name);
    }

    public boolean contains(ScreenId id) {
        return service.find(id).isPresent();
    }

    public ActionOutcome create(String name, String dimension, ScreenBounds bounds) {
        return service.create(owner, name, dimension, bounds);
    }

    public ActionOutcome apply(ScreenId id, long expectedRevision, ScreenAction action) {
        return service.apply(owner, id, expectedRevision, action);
    }

    public void reportDuration(ScreenId id, String mediaUrl, long durationMs) {
        service.reportDuration(id, mediaUrl, durationMs);
    }

    /** Playlist advances; call about once per second. */
    public void tick() {
        service.tick();
    }

    @Override
    public void close() {
        saver.close();
    }

    private record Owner(UUID id, String name) implements Actor {
        @Override
        public boolean hasPermission(Permission permission) {
            return true;
        }
    }

    private static final class Log implements ServerLog {
        @Override
        public void info(String message) {
            CollinsClient.LOG.info(message);
        }

        @Override
        public void warn(String message) {
            CollinsClient.LOG.warn(message);
        }

        @Override
        public void error(String message, Throwable cause) {
            CollinsClient.LOG.error(message, cause);
        }
    }
}
