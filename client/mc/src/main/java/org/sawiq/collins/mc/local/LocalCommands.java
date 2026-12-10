package org.sawiq.collins.mc.local;

import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.screen.BlockPos;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.domain.screen.ScreenBounds;
import org.sawiq.collins.mc.ClientConfig;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.compat.GuiAccess;
import org.sawiq.collins.mc.compat.McCompat;
import org.sawiq.collins.mc.compat.McServerCompat;
import org.sawiq.collins.server.command.CommandArguments;
import org.sawiq.collins.mc.ui.EditorScreen;
import org.sawiq.collins.mc.ui.ScreensScreen;
import org.sawiq.collins.mc.ui.SettingsScreen;
import org.sawiq.collins.protocol.action.ScreenAction;
import org.sawiq.collins.protocol.model.ScreenState;
import org.sawiq.collins.server.command.SelectionStore;
import org.sawiq.collins.server.command.TimeParser;
import org.sawiq.collins.server.screen.ActionOutcome;
import org.sawiq.collins.server.screen.ScreenService;

/**
 * {@code /collinsc}: personal screens, invitations and player settings. Runs entirely on the client, so it
 * works on any server and in single player.
 *
 * @param <S> the loader's client command source type
 */
public final class LocalCommands<S> {

    private static final CommandArguments ARGS = McServerCompat.commandArguments();

    private final CollinsClient client;
    private final BiConsumer<S, Component> feedback;

    /** @param feedback shows a message to the player for a given source */
    public LocalCommands(CollinsClient client, BiConsumer<S, Component> feedback) {
        this.client = client;
        this.feedback = feedback;
    }

    public LiteralArgumentBuilder<S> build() {
        return LiteralArgumentBuilder.<S>literal("collinsc")
                .then(literal("pos1").executes(ctx -> corner(ctx.getSource(), 1)))
                .then(literal("pos2").executes(ctx -> corner(ctx.getSource(), 2)))
                .then(literal("create").then(nameArg().executes(ctx -> create(ctx.getSource(), name(ctx)))))
                .then(literal("list").executes(ctx -> list(ctx.getSource())))
                .then(literal("settings").executes(ctx -> open(() -> new SettingsScreen(null))))
                .then(literal("screens").executes(ctx -> open(ScreensScreen::new)))
                .then(literal("edit").then(nameArg().executes(ctx -> withScreen(ctx, screen -> edit(screen)))))
                .then(literal("remove").then(nameArg().executes(ctx -> act(ctx, new ScreenAction.Delete()))))
                .then(literal("play").then(nameArg().executes(ctx -> act(ctx, new ScreenAction.Play()))))
                .then(literal("pause").then(nameArg().executes(ctx -> act(ctx, new ScreenAction.Pause()))))
                .then(literal("stop").then(nameArg().executes(ctx -> act(ctx, new ScreenAction.Stop()))))
                .then(urlCommand())
                .then(seekCommand())
                .then(inviteCommand())
                .then(shareCommand())
                .then(proxyCommand());
    }

    private LiteralArgumentBuilder<S> urlCommand() {
        RequiredArgumentBuilder<S, String> url = RequiredArgumentBuilder.<S, String>argument("url", ARGS.greedyString())
                .executes(ctx -> act(ctx, new ScreenAction.SetMedia(MediaRef.of(StringArgumentType.getString(ctx, "url")))));
        return literal("url").then(nameArg().then(url));
    }

    private LiteralArgumentBuilder<S> seekCommand() {
        RequiredArgumentBuilder<S, String> time = RequiredArgumentBuilder.<S, String>argument("time", ARGS.greedyString())
                .executes(this::seek);
        return literal("seek").then(nameArg().then(time));
    }

    private LiteralArgumentBuilder<S> inviteCommand() {
        return literal("invite")
                .then(literal("accept").then(idArg().executes(ctx ->
                        reply(ctx.getSource(), client.invites().accept(LongArgumentType.getLong(ctx, "id"))))))
                .then(literal("ignore").then(idArg().executes(ctx ->
                        reply(ctx.getSource(), client.invites().ignore(LongArgumentType.getLong(ctx, "id"))))))
                .then(literal("send").then(nameArg().executes(ctx -> withScreen(ctx, screen ->
                        reply(ctx.getSource(), client.invites().send(ScreenState.of(screen)))))));
    }

    /** Targets of the Approve / Decline buttons in share request prompts. */
    private LiteralArgumentBuilder<S> shareCommand() {
        return literal("share")
                .then(literal("approve").then(shareIdArg().executes(ctx -> answerShare(ctx, true))))
                .then(literal("decline").then(shareIdArg().executes(ctx -> answerShare(ctx, false))));
    }

    private RequiredArgumentBuilder<S, String> shareIdArg() {
        return RequiredArgumentBuilder.argument("share", ARGS.word());
    }

    private int answerShare(CommandContext<S> ctx, boolean approve) {
        UUID shareId;
        try {
            shareId = UUID.fromString(StringArgumentType.getString(ctx, "share"));
        } catch (IllegalArgumentException e) {
            return reply(ctx.getSource(), Component.translatable("collins.share.gone"));
        }
        return reply(ctx.getSource(), client.shares().answer(shareId, approve));
    }

    private LiteralArgumentBuilder<S> proxyCommand() {
        RequiredArgumentBuilder<S, String> address = RequiredArgumentBuilder.<S, String>argument("proxy", ARGS.greedyString())
                .executes(ctx -> setProxy(ctx.getSource(), StringArgumentType.getString(ctx, "proxy")));
        return literal("proxy").then(literal("off").executes(ctx -> setProxy(ctx.getSource(), "")))
                .then(literal("set").then(address));
    }

    private LiteralArgumentBuilder<S> literal(String name) {
        return LiteralArgumentBuilder.literal(name);
    }

    private RequiredArgumentBuilder<S, String> nameArg() {
        return RequiredArgumentBuilder.<S, String>argument("name", ARGS.string()).suggests((ctx, builder) -> {
            client.localScreens().ifPresent(local -> local.all().forEach(screen -> builder.suggest(quoted(screen.name()))));
            return builder.buildFuture();
        });
    }

    private RequiredArgumentBuilder<S, Long> idArg() {
        return RequiredArgumentBuilder.argument("id", ARGS.longArg(1));
    }

    private static <S> String name(CommandContext<S> ctx) {
        return StringArgumentType.getString(ctx, "name");
    }

    private int corner(S source, int corner) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !(minecraft.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            return reply(source, Component.translatable("collins.local.no_target"));
        }
        var pos = hit.getBlockPos();
        client.selections().setCorner(selfId(), McCompat.dimensionId(minecraft.level), corner,
                new BlockPos(pos.getX(), pos.getY(), pos.getZ()));
        return reply(source, Component.translatable("collins.local.corner", corner, pos.getX(), pos.getY(), pos.getZ()));
    }

    private int create(S source, String name) {
        Minecraft minecraft = Minecraft.getInstance();
        Optional<LocalScreens> local = client.localScreens();
        if (local.isEmpty() || minecraft.player == null || minecraft.level == null) {
            return reply(source, Component.translatable("collins.invite.unavailable"));
        }
        Optional<SelectionStore.Selection> selection = client.selections().get(selfId());
        String dimension = McCompat.dimensionId(minecraft.level);
        if (selection.isEmpty() || !selection.get().dimension().equals(dimension)) {
            return reply(source, Component.translatable("collins.local.no_selection"));
        }
        var eye = minecraft.player.getEyePosition(1f);
        Optional<ScreenBounds> bounds;
        try {
            bounds = selection.get().toBounds(eye.x, eye.y, eye.z);
        } catch (IllegalArgumentException e) {
            bounds = Optional.empty();
        }
        if (bounds.isEmpty()) {
            return reply(source, Component.translatable("collins.local.not_flat"));
        }
        ActionOutcome outcome = local.get().create(name, dimension, bounds.get());
        if (!outcome.isSuccess()) {
            return reply(source, Component.translatable(outcome.messageKey()));
        }
        client.selections().clear(selfId());
        return reply(source, Component.translatable("collins.local.created", name));
    }

    private int list(S source) {
        Optional<LocalScreens> local = client.localScreens();
        if (local.isEmpty() || local.get().all().isEmpty()) {
            return reply(source, Component.translatable("collins.local.none"));
        }
        for (Screen screen : local.get().all()) {
            String media = screen.media().isPresent() ? screen.media().url() : "—";
            feedback.accept(source, Component.literal("• " + screen.name() + "  " + media));
        }
        return 1;
    }

    private int edit(Screen screen) {
        Minecraft minecraft = Minecraft.getInstance();
        client.localScreens().ifPresent(local ->
                minecraft.execute(() -> GuiAccess.setScreen(EditorScreen.forPersonal(local, ScreenState.of(screen)))));
        return 1;
    }

    private int open(Supplier<net.minecraft.client.gui.screens.Screen> screen) {
        // The chat screen closes after the command runs; open ours after that.
        Minecraft.getInstance().execute(() -> GuiAccess.setScreen(screen.get()));
        return 1;
    }

    private int seek(CommandContext<S> ctx) {
        OptionalLong millis = TimeParser.parseMillis(StringArgumentType.getString(ctx, "time"));
        if (millis.isEmpty()) {
            return reply(ctx.getSource(), Component.translatable("collins.local.bad_time"));
        }
        return act(ctx, new ScreenAction.Seek(millis.getAsLong()));
    }

    private int act(CommandContext<S> ctx, ScreenAction action) {
        return withScreen(ctx, screen -> {
            ActionOutcome outcome = client.localScreens().orElseThrow()
                    .apply(screen.id(), ScreenService.ANY_REVISION, action);
            return reply(ctx.getSource(), outcome.isSuccess()
                    ? Component.translatable("collins.editor.saved")
                    : Component.translatable(outcome.messageKey()));
        });
    }

    private int withScreen(CommandContext<S> ctx, Function<Screen, Integer> body) {
        Optional<Screen> screen = client.localScreens().flatMap(local -> local.findByName(name(ctx)));
        if (screen.isEmpty()) {
            return reply(ctx.getSource(), Component.translatable("collins.local.unknown"));
        }
        return body.apply(screen.get());
    }

    private int setProxy(S source, String proxy) {
        ClientConfig current = client.config();
        client.updateConfig(new ClientConfig(current.enabled(), current.volume(), current.maxActive(), current.maxDistance(),
                current.maxHeight(), current.hardwareDecode(), proxy, current.invites()));
        return reply(source, proxy.isBlank() ? Component.translatable("collins.local.proxy_off")
                : Component.translatable("collins.local.proxy_on", proxy));
    }

    private int reply(S source, Component message) {
        feedback.accept(source, message);
        return 1;
    }

    private static UUID selfId() {
        var player = Minecraft.getInstance().player;
        return player == null ? new UUID(0, 1) : player.getUUID();
    }

    private static String quoted(String name) {
        boolean plain = name.chars().allMatch(c -> Character.isLetterOrDigit(c) && c < 128 || c == '_' || c == '-' || c == '.');
        return plain ? name : '"' + name.replace("\"", "\\\"") + '"';
    }
}
