package org.sawiq.collins.server.command;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.tree.LiteralCommandNode;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Function;
import java.util.function.Supplier;
import org.sawiq.collins.domain.access.Actor;
import org.sawiq.collins.domain.access.Permission;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.playback.PlaybackMode;
import org.sawiq.collins.domain.screen.BlockPos;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.domain.screen.ScreenBounds;
import org.sawiq.collins.protocol.action.ScreenAction;
import org.sawiq.collins.server.i18n.ServerMessages;
import org.sawiq.collins.server.screen.ActionOutcome;
import org.sawiq.collins.server.screen.ScreenService;
import org.sawiq.collins.server.share.ShareDesk;

/**
 * The {@code /collins} command tree, built once and registered by every server platform.
 *
 * <p>Commands are a thin text front-end over {@link ScreenService}: they never bypass its permission checks,
 * so a player can do exactly the same through commands as through the editor UI.
 *
 * @param <S> the platform's Brigadier source type
 */
public final class CollinsCommands<S> {

    private static final String SCREEN = "screen";

    private final Supplier<ScreenService> screenService;
    private final SelectionStore selections;
    private final CommandBridge<S> bridge;
    private final ShareCommands<S> shareCommands;

    /**
     * @param screenService the current service; mod servers register commands before the world (and therefore
     *                      the service) exists, and again on every {@code /reload}
     * @param shareDesk     the current share requests, supplied the same way
     */
    public CollinsCommands(Supplier<ScreenService> screenService, Supplier<ShareDesk> shareDesk, SelectionStore selections,
                           CommandBridge<S> bridge) {
        this.screenService = screenService;
        this.selections = selections;
        this.bridge = bridge;
        this.shareCommands = new ShareCommands<>(shareDesk, bridge);
    }

    private ScreenService screens() {
        ScreenService service = screenService.get();
        if (service == null) {
            throw new IllegalStateException("Collins is not running on this server yet");
        }
        return service;
    }

    public LiteralCommandNode<S> build(String rootName) {
        LiteralArgumentBuilder<S> root = LiteralArgumentBuilder.<S>literal(rootName)
                .then(literal("pos1").executes(ctx -> setCorner(ctx.getSource(), 1)))
                .then(literal("pos2").executes(ctx -> setCorner(ctx.getSource(), 2)))
                .then(createCommand())
                .then(literal("list").executes(ctx -> list(ctx.getSource())))
                .then(literal("info").then(screenArg().executes(ctx -> withScreen(ctx, screen -> info(ctx.getSource(), screen)))))
                .then(simpleAction("remove", new ScreenAction.Delete()))
                .then(simpleAction("play", new ScreenAction.Play()))
                .then(simpleAction("pause", new ScreenAction.Pause()))
                .then(simpleAction("stop", new ScreenAction.Stop()))
                .then(urlCommand())
                .then(seekCommand())
                .then(loopCommand())
                .then(modeCommand())
                .then(volumeCommand())
                .then(radiusCommand())
                .then(playlistCommand())
                .then(shareCommands.build())
                .then(literal("reload")
                        .requires(bridge.arguments().requirement(source -> bridge.actor(source).hasPermission(Permission.ADMIN_RELOAD)))
                        .executes(ctx -> reload(ctx.getSource())));
        return root.build();
    }

    private LiteralArgumentBuilder<S> createCommand() {
        RequiredArgumentBuilder<S, String> name = RequiredArgumentBuilder.<S, String>argument("name", bridge.arguments().string())
                .executes(ctx -> create(ctx.getSource(), StringArgumentType.getString(ctx, "name")));
        return literal("create").then(name);
    }

    private LiteralArgumentBuilder<S> simpleAction(String name, ScreenAction action) {
        return literal(name).then(screenArg().executes(ctx -> act(ctx, action)));
    }

    private LiteralArgumentBuilder<S> urlCommand() {
        RequiredArgumentBuilder<S, String> url = RequiredArgumentBuilder.<S, String>argument("url", bridge.arguments().greedyString())
                .executes(ctx -> act(ctx, new ScreenAction.SetMedia(MediaRef.of(StringArgumentType.getString(ctx, "url")))));
        return literal("url").then(screenArg().then(url));
    }

    private LiteralArgumentBuilder<S> seekCommand() {
        RequiredArgumentBuilder<S, String> time = RequiredArgumentBuilder.<S, String>argument("time", bridge.arguments().greedyString())
                .executes(this::seek);
        return literal("seek").then(screenArg().then(time));
    }

    private LiteralArgumentBuilder<S> loopCommand() {
        RequiredArgumentBuilder<S, Boolean> enabled = RequiredArgumentBuilder.<S, Boolean>argument("enabled", bridge.arguments().bool())
                .executes(ctx -> act(ctx, new ScreenAction.SetLoop(BoolArgumentType.getBool(ctx, "enabled"))));
        return literal("loop").then(screenArg().then(enabled));
    }

    private LiteralArgumentBuilder<S> modeCommand() {
        RequiredArgumentBuilder<S, String> screen = screenArg();
        for (PlaybackMode mode : PlaybackMode.values()) {
            screen.then(literal(mode.name().toLowerCase(Locale.ROOT)).executes(ctx -> act(ctx, new ScreenAction.SetMode(mode))));
        }
        return literal("mode").then(screen);
    }

    private LiteralArgumentBuilder<S> volumeCommand() {
        RequiredArgumentBuilder<S, Integer> percent = RequiredArgumentBuilder.<S, Integer>argument("percent", bridge.arguments().integer(0, 200))
                .executes(ctx -> withScreen(ctx, screen -> apply(ctx.getSource(), screen, new ScreenAction.SetSettings(
                        screen.settings().withVolume(IntegerArgumentType.getInteger(ctx, "percent") / 100f)))));
        return literal("volume").then(screenArg().then(percent));
    }

    private LiteralArgumentBuilder<S> radiusCommand() {
        RequiredArgumentBuilder<S, Integer> blocks = RequiredArgumentBuilder.<S, Integer>argument("blocks", bridge.arguments().integer(1, 256))
                .executes(ctx -> withScreen(ctx, screen -> apply(ctx.getSource(), screen, new ScreenAction.SetSettings(
                        screen.settings().withHearRadius(IntegerArgumentType.getInteger(ctx, "blocks"))))));
        return literal("radius").then(screenArg().then(blocks));
    }

    private LiteralArgumentBuilder<S> playlistCommand() {
        RequiredArgumentBuilder<S, String> url = RequiredArgumentBuilder.<S, String>argument("url", bridge.arguments().greedyString())
                .executes(ctx -> act(ctx, new ScreenAction.PlaylistAdd(MediaRef.of(StringArgumentType.getString(ctx, "url")))));
        RequiredArgumentBuilder<S, Boolean> loop = RequiredArgumentBuilder.<S, Boolean>argument("enabled", bridge.arguments().bool())
                .executes(ctx -> withScreen(ctx, screen -> apply(ctx.getSource(), screen, new ScreenAction.PlaylistOptions(
                        BoolArgumentType.getBool(ctx, "enabled"), screen.playlist().autoAdvance()))));
        RequiredArgumentBuilder<S, String> screen = screenArg()
                .then(literal("list").executes(ctx -> withScreen(ctx, target -> playlist(ctx.getSource(), target))))
                .then(literal("add").then(url))
                .then(literal("remove").then(entryArg().executes(ctx -> act(ctx, new ScreenAction.PlaylistRemove(entryIndex(ctx))))))
                .then(literal("jump").then(entryArg().executes(ctx -> act(ctx, new ScreenAction.PlaylistJump(entryIndex(ctx))))))
                .then(literal("clear").executes(ctx -> act(ctx, new ScreenAction.PlaylistClear())))
                .then(literal("loop").then(loop));
        return literal("playlist").then(screen);
    }

    private LiteralArgumentBuilder<S> literal(String name) {
        return LiteralArgumentBuilder.literal(name);
    }

    private RequiredArgumentBuilder<S, String> screenArg() {
        SuggestionProvider<S> suggestions = (ctx, builder) -> {
            String typed = builder.getRemaining().toLowerCase(Locale.ROOT);
            for (Screen screen : screens().all()) {
                String name = quoteIfNeeded(screen.name());
                if (name.toLowerCase(Locale.ROOT).startsWith(typed) || screen.name().toLowerCase(Locale.ROOT).startsWith(typed)) {
                    builder.suggest(name);
                }
            }
            return builder.buildFuture();
        };
        return RequiredArgumentBuilder.<S, String>argument(SCREEN, bridge.arguments().string()).suggests(bridge.arguments().suggestions(suggestions));
    }

    private RequiredArgumentBuilder<S, Integer> entryArg() {
        return RequiredArgumentBuilder.argument("number", bridge.arguments().integer(1, 200));
    }

    private static <S> int entryIndex(CommandContext<S> ctx) {
        return IntegerArgumentType.getInteger(ctx, "number") - 1;
    }

    private int setCorner(S source, int corner) {
        Optional<CommandBridge.Location> location = bridge.location(source);
        if (location.isEmpty()) {
            return fail(source, "collins.error.player_only");
        }
        Optional<BlockPos> target = bridge.targetBlock(source);
        if (target.isEmpty()) {
            return fail(source, "collins.error.no_target");
        }
        BlockPos pos = target.get();
        selections.setCorner(bridge.actor(source).id(), location.get().dimension(), corner, pos);
        return ok(source, "collins.pos.set", corner, Integer.toString(pos.x()), Integer.toString(pos.y()), Integer.toString(pos.z()));
    }

    private int create(S source, String name) {
        Actor actor = bridge.actor(source);
        Optional<CommandBridge.Location> location = bridge.location(source);
        if (location.isEmpty()) {
            return fail(source, "collins.error.player_only");
        }
        CommandBridge.Location here = location.get();
        Optional<SelectionStore.Selection> selection = selections.get(actor.id());
        if (selection.isEmpty()) {
            return fail(source, "collins.error.no_selection");
        }
        if (!selection.get().dimension().equals(here.dimension())) {
            return fail(source, "collins.error.selection_dimension");
        }
        if (selection.get().first() == null || selection.get().second() == null) {
            return fail(source, "collins.error.no_selection");
        }
        Optional<ScreenBounds> bounds;
        try {
            bounds = selection.get().toBounds(here.x(), here.y(), here.z());
        } catch (IllegalArgumentException e) {
            bounds = Optional.empty();
        }
        if (bounds.isEmpty()) {
            return fail(source, "collins.error.not_flat");
        }
        ActionOutcome outcome = screens().create(actor, name, here.dimension(), bounds.get());
        if (!outcome.isSuccess()) {
            return fail(source, outcome.messageKey(), screens().rules().maxScreenSideBlocks());
        }
        selections.clear(actor.id());
        ScreenBounds created = outcome.screen().orElseThrow().bounds();
        return ok(source, "collins.screen.created", name, created.widthBlocks(), created.heightBlocks());
    }

    private int list(S source) {
        List<Screen> all = screens().all();
        if (all.isEmpty()) {
            return ok(source, "collins.screen.list.empty");
        }
        String locale = bridge.locale(source);
        bridge.reply(source, ServerMessages.get(locale, "collins.screen.list.header", all.size()), false);
        for (Screen screen : all) {
            String media = screen.media().isPresent() ? screen.media().url() : ServerMessages.get(locale, "collins.screen.no_media");
            bridge.reply(source, ServerMessages.get(locale, "collins.screen.list.entry", screen.name(), modeName(locale, screen.mode()), media), false);
        }
        return 1;
    }

    private int info(S source, Screen screen) {
        String locale = bridge.locale(source);
        BlockPos min = screen.bounds().min();
        String media = screen.media().isPresent() ? screen.media().url() : ServerMessages.get(locale, "collins.screen.no_media");
        bridge.reply(source, ServerMessages.get(locale, "collins.screen.info", screen.name(), modeName(locale, screen.mode()),
                screen.bounds().widthBlocks(), screen.bounds().heightBlocks(), Integer.toString(min.x()), Integer.toString(min.y()),
                Integer.toString(min.z()), screen.owner().toString(), media), false);
        return 1;
    }

    private int playlist(S source, Screen screen) {
        String locale = bridge.locale(source);
        List<MediaRef> entries = screen.playlist().entries();
        if (entries.isEmpty()) {
            return ok(source, "collins.playlist.empty");
        }
        bridge.reply(source, ServerMessages.get(locale, "collins.playlist.header", screen.name(), entries.size()), false);
        for (int i = 0; i < entries.size(); i++) {
            MediaRef entry = entries.get(i);
            String label = entry.title().isEmpty() ? entry.url() : entry.title();
            String marker = i == screen.playlist().currentIndex() ? "> " : "";
            bridge.reply(source, marker + ServerMessages.get(locale, "collins.playlist.entry", i + 1, label), false);
        }
        return 1;
    }

    private int seek(CommandContext<S> ctx) {
        OptionalLong millis = TimeParser.parseMillis(StringArgumentType.getString(ctx, "time"));
        if (millis.isEmpty()) {
            return fail(ctx.getSource(), "collins.error.bad_time");
        }
        return act(ctx, new ScreenAction.Seek(millis.getAsLong()));
    }

    private int reload(S source) {
        if (!bridge.actor(source).hasPermission(Permission.ADMIN_RELOAD)) {
            return fail(source, "collins.error.forbidden");
        }
        Optional<String> failure = bridge.reload();
        if (failure.isPresent()) {
            return fail(source, "collins.reload.failed", failure.get());
        }
        return ok(source, "collins.reload.done");
    }

    private int act(CommandContext<S> ctx, ScreenAction action) {
        return withScreen(ctx, screen -> apply(ctx.getSource(), screen, action));
    }

    private int withScreen(CommandContext<S> ctx, Function<Screen, Integer> body) {
        String name = StringArgumentType.getString(ctx, SCREEN);
        Optional<Screen> screen = screens().findByName(name);
        if (screen.isEmpty()) {
            return fail(ctx.getSource(), "collins.error.not_found");
        }
        return body.apply(screen.get());
    }

    private int apply(S source, Screen screen, ScreenAction action) {
        ActionOutcome outcome = screens().apply(bridge.actor(source), screen.id(), ScreenService.ANY_REVISION, action);
        if (!outcome.isSuccess()) {
            return fail(source, outcome.messageKey());
        }
        if (action instanceof ScreenAction.Delete) {
            return ok(source, "collins.screen.removed", screen.name());
        }
        return ok(source, "collins.ok");
    }

    private int ok(S source, String key, Object... args) {
        bridge.reply(source, ServerMessages.get(bridge.locale(source), key, args), false);
        return 1;
    }

    private int fail(S source, String key, Object... args) {
        bridge.reply(source, ServerMessages.get(bridge.locale(source), key, args), true);
        return 0;
    }

    private static String modeName(String locale, PlaybackMode mode) {
        return ServerMessages.get(locale, "collins.mode." + mode.name().toLowerCase(Locale.ROOT));
    }

    private static String quoteIfNeeded(String name) {
        boolean plain = name.chars().allMatch(c -> (c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                || c == '_' || c == '-' || c == '.' || c == '+');
        return plain ? name : '"' + name.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }
}
