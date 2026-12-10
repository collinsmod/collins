package org.sawiq.collins.server;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.LongSupplier;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.server.command.CollinsCommands;
import org.sawiq.collins.server.command.CommandBridge;
import org.sawiq.collins.server.command.SelectionStore;
import org.sawiq.collins.server.config.ServerConfigFile;
import org.sawiq.collins.server.config.ServerRules;
import org.sawiq.collins.server.net.ServerNetwork;
import org.sawiq.collins.server.platform.ServerLog;
import org.sawiq.collins.server.screen.ScreenService;
import org.sawiq.collins.server.share.ShareService;
import org.sawiq.collins.server.storage.CoalescingSaver;
import org.sawiq.collins.server.storage.JsonScreenRepository;

/**
 * Everything a server platform needs, wired once. Platform adapters only translate events, packets, commands and
 * schedulers to these calls.
 *
 * <p>Lifecycle: {@link #start(Path, String, ServerLog)} on enable, {@link #tick()} about once per second,
 * {@link #close()} on disable.
 */
public final class CollinsServerRuntime implements AutoCloseable {

    private static final long SAVE_DELAY_MS = 400;

    private final Path dataDirectory;
    private final ServerLog log;
    private final ScreenService screens;
    private final ShareService shares;
    private final ServerNetwork network;
    private final SelectionStore selections = new SelectionStore();
    private final CoalescingSaver saver;

    private CollinsServerRuntime(Path dataDirectory, String version, ServerLog log, ServerRules rules, List<Screen> loaded,
                                 JsonScreenRepository repository) {
        LongSupplier clock = System::currentTimeMillis;
        this.dataDirectory = dataDirectory;
        this.log = log;
        this.screens = new ScreenService(rules, clock);
        this.screens.load(loaded);
        this.shares = new ShareService(screens, clock);
        this.network = new ServerNetwork(screens, shares, clock, version, log);
        this.saver = new CoalescingSaver(repository, screens::all, log, SAVE_DELAY_MS);
        this.screens.addListener(event -> saver.markDirty());
    }

    /**
     * Loads configuration and screens. A corrupt screen file is a hard error: starting empty would overwrite it
     * on the next save and lose every screen.
     */
    public static CollinsServerRuntime start(Path dataDirectory, String version, ServerLog log) throws IOException {
        ServerRules rules = ServerConfigFile.load(dataDirectory.resolve("config.properties"));
        JsonScreenRepository repository = new JsonScreenRepository(dataDirectory.resolve("screens.json"));
        List<Screen> loaded = repository.loadAll();
        log.info("Collins " + version + ": loaded " + loaded.size() + " screens");
        if (repository.skippedOnLoad() > 0) {
            log.warn("Skipped " + repository.skippedOnLoad() + " unreadable screens in " + repository.file()
                    + "; the original file was copied next to it with a .broken suffix");
        }
        return new CollinsServerRuntime(dataDirectory, version, log, rules, loaded, repository);
    }

    public ScreenService screens() {
        return screens;
    }

    public ServerNetwork network() {
        return network;
    }

    public SelectionStore selections() {
        return selections;
    }

    public <S> CollinsCommands<S> commands(CommandBridge<S> bridge) {
        return new CollinsCommands<>(() -> screens, () -> network, selections, bridge);
    }

    /** Re-reads {@code config.properties}; returns a failure message or empty. */
    public Optional<String> reloadConfig() {
        try {
            screens.updateRules(ServerConfigFile.load(dataDirectory.resolve("config.properties")));
            return Optional.empty();
        } catch (IOException e) {
            log.error("Could not reload Collins config", e);
            return Optional.of(e.getMessage());
        }
    }

    /** Imports screens from another source (for example the v1 YAML files) if there are none yet. */
    public int importIfEmpty(List<Screen> imported) {
        if (!screens.all().isEmpty() || imported.isEmpty()) {
            return 0;
        }
        screens.load(imported);
        saver.markDirty();
        return imported.size();
    }

    public void tick() {
        network.tick();
    }

    @Override
    public void close() {
        saver.close();
    }
}
