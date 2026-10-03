package org.sawiq.collins.mc.ui;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import org.sawiq.collins.client.net.ClientConnection;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.playback.PlaybackMode;
import org.sawiq.collins.domain.screen.FitMode;
import org.sawiq.collins.domain.screen.ScreenSettings;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.compat.GuiAccess;
import org.sawiq.collins.mc.compat.CollinsScreen;
import org.sawiq.collins.mc.compat.UiCanvas;
import org.sawiq.collins.mc.local.LocalScreens;
import org.sawiq.collins.mc.playback.ScreenPlayer;
import org.sawiq.collins.protocol.action.ActionKind;
import org.sawiq.collins.protocol.action.ScreenAction;
import org.sawiq.collins.protocol.model.ScreenState;
import org.sawiq.collins.protocol.packet.ResultCode;
import org.sawiq.collins.protocol.packet.clientbound.ClientboundPackets;

/**
 * Editor for one server screen, opened with Shift + right click.
 *
 * <p>The server decided which actions this player may use; buttons for the rest are disabled. Every change is
 * sent with the revision shown here, so a stale editor gets a conflict instead of overwriting newer edits.
 */
public final class EditorScreen extends CollinsScreen {

    private static final int PANEL_WIDTH = 330;
    private static final int ROW = 24;
    private static final int TEXT = 0xFFE6E6EA;
    private static final int MUTED = 0xFF9A9AA6;
    private static final int ERROR = 0xFFFF6B6B;
    private static final int PANEL = 0xE0141418;
    private static final int ACCENT = 0xFF6366F1;

    private final ScreenEditing editing;
    private final Set<ActionKind> allowed;
    private ScreenState state;
    private EditBox urlField;
    private Component message = Component.empty();
    private boolean messageIsError;

    private EditorScreen(ScreenEditing editing, ScreenState state, Set<ActionKind> allowed, Component denied) {
        super(Component.translatable("collins.editor.title"));
        this.editing = editing;
        this.state = state;
        this.allowed = Set.copyOf(allowed);
        if (denied != null) {
            this.message = denied;
            this.messageIsError = true;
        }
    }

    /** Editor for a server screen with the actions the server allowed. */
    public static EditorScreen forServer(ClientConnection connection, ClientboundPackets.EditorOpened opened) {
        if (opened.result() != ResultCode.OK || opened.view().isEmpty()) {
            return new EditorScreen(ScreenEditing.server(connection), null, Set.of(),
                    Component.translatable("collins.error." + opened.result().name().toLowerCase(Locale.ROOT)));
        }
        var view = opened.view().get();
        return new EditorScreen(ScreenEditing.server(connection), view.screen(), view.allowedActions(), null);
    }

    /** Editor for one of the player's personal screens; everything is allowed. */
    public static EditorScreen forPersonal(LocalScreens screens, ScreenState state) {
        return new EditorScreen(ScreenEditing.local(screens), state, EnumSet.allOf(ActionKind.class), null);
    }

    @Override
    protected void init() {
        if (state == null) {
            addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
                    .bounds(width / 2 - 50, height / 2 + 20, 100, 20).build());
            return;
        }
        int left = (width - PANEL_WIDTH) / 2;
        int top = height / 2 - 80;

        urlField = new EditBox(font, left, top + ROW, PANEL_WIDTH - 84, 20, Component.translatable("collins.editor.url"));
        urlField.setMaxLength(2048);
        urlField.setValue(state.media().url());
        urlField.setHint(Component.translatable("collins.editor.url_hint"));
        addRenderableWidget(urlField);
        addShowButton(left + PANEL_WIDTH - 80, top + ROW);

        int y = top + ROW * 2 + 4;
        int w = (PANEL_WIDTH - 12) / 4;
        addAction(Button.builder(Component.literal("−10s"), b -> seekBy(-10_000)).bounds(left, y, w, 20).build(), ActionKind.SEEK);
        addAction(Button.builder(Component.translatable("collins.editor.play_pause"), b -> togglePause())
                .bounds(left + w + 4, y, w, 20).build(), ActionKind.PLAY);
        addAction(Button.builder(Component.translatable("collins.editor.stop"), b -> perform(new ScreenAction.Stop()))
                .bounds(left + (w + 4) * 2, y, w, 20).build(), ActionKind.STOP);
        addAction(Button.builder(Component.literal("+10s"), b -> seekBy(10_000)).bounds(left + (w + 4) * 3, y, w, 20).build(), ActionKind.SEEK);

        y += ROW;
        addAction(Button.builder(modeLabel(), b -> cycleMode()).bounds(left, y, w * 2 + 4, 20).build(), ActionKind.SET_MODE);
        addAction(Button.builder(Component.literal("−"), b -> changeVolume(-0.1f)).bounds(left + (w + 4) * 2, y, 30, 20).build(),
                ActionKind.SET_SETTINGS);
        addAction(Button.builder(Component.literal("+"), b -> changeVolume(0.1f))
                .bounds(left + PANEL_WIDTH - 30, y, 30, 20).build(), ActionKind.SET_SETTINGS);

        y += ROW;
        addAction(Button.builder(fitLabel(), b -> cycleFit()).bounds(left, y, w, 20).build(), ActionKind.SET_SETTINGS);
        addAction(Button.builder(loopLabel(), b -> perform(new ScreenAction.SetLoop(!state.timeline().loop())))
                .bounds(left + w + 4, y, w, 20).build(), ActionKind.SET_LOOP);
        addAction(Button.builder(Component.translatable("collins.editor.delete"), b -> confirmDelete())
                .bounds(left + PANEL_WIDTH - w, y, w, 20).build(), ActionKind.DELETE);
        if (editing.isPersonal()) {
            addRenderableWidget(Button.builder(Component.translatable("collins.editor.invite"), b -> invite())
                    .bounds(left + (w + 4) * 2, y, w, 20).build());
        }

        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
                .bounds(left + PANEL_WIDTH / 2 - 50, top + ROW * 6 + 8, 100, 20).build());
    }

    /** "Show" for editors; "Ask to show" for players who may only request a share. */
    private void addShowButton(int x, int y) {
        if (allowed.contains(ActionKind.SET_MEDIA) || !editing.canRequestShare()) {
            addAction(Button.builder(Component.translatable("collins.editor.show"), b -> setMedia())
                    .bounds(x, y, 80, 20).build(), ActionKind.SET_MEDIA);
            return;
        }
        addRenderableWidget(Button.builder(Component.translatable("collins.editor.ask"), b -> requestShare())
                .bounds(x, y, 80, 20).build());
    }

    private void addAction(Button button, ActionKind kind) {
        button.active = allowed.contains(kind);
        addRenderableWidget(button);
    }

    @Override
    protected void drawBehindWidgets(UiCanvas canvas) {
        refreshState();
        int left = (width - PANEL_WIDTH) / 2;
        int top = height / 2 - 80;
        canvas.fill(left - 10, top - 10, left + PANEL_WIDTH + 10, top + ROW * 7 + 6, PANEL);
        canvas.fill(left - 10, top - 10, left + PANEL_WIDTH + 10, top - 8, ACCENT);
    }

    @Override
    protected void drawOverWidgets(UiCanvas canvas) {
        int left = (width - PANEL_WIDTH) / 2;
        int top = height / 2 - 80;
        if (state == null) {
            canvas.centeredText(font, message, width / 2, height / 2 - 10, ERROR);
            return;
        }
        canvas.text(font, state.name(), left, top + 2, TEXT);
        canvas.text(font, statusLine(), left + 120, top + 2, MUTED);
        int volume = Math.round(state.settings().volume() * 100);
        int volumeX = left + (PANEL_WIDTH - 12) / 4 * 2 + 8 + 34;
        canvas.text(font, Component.translatable("collins.editor.volume", volume), volumeX, top + ROW * 3 + 10, TEXT);
        canvas.text(font, playerLine(), left, top + ROW * 5 + 4, MUTED);
        canvas.text(font, message, left, top + ROW * 5 + 16, messageIsError ? ERROR : MUTED);
    }

    private void refreshState() {
        if (state != null) {
            editing.current(state.id()).ifPresent(latest -> {
                if (latest.revision() > state.revision()) {
                    state = latest;
                }
            });
        }
    }

    private String statusLine() {
        long position = state.timeline().positionAt(editing.nowMs());
        String time = formatTime(position) + (state.timeline().hasKnownDuration() ? " / " + formatTime(state.timeline().durationMs()) : "");
        return (state.timeline().paused() ? "⏸ " : "▶ ") + time;
    }

    private Component playerLine() {
        return CollinsClient.get().flatMap(c -> c.playback()).flatMap(p -> p.player(state.id())).map(player -> {
            if (player.phase() == ScreenPlayer.Phase.FAILED) {
                return (Component) Component.translatable("collins.editor.failed", player.error());
            }
            String quality = player.texture().hasPicture() ? player.texture().width() + "×" + player.texture().height() : "";
            String platform = player.resolved().map(r -> r.platform()).orElse("");
            return (Component) Component.translatable("collins.editor.phase." + player.phase().name().toLowerCase(Locale.ROOT),
                    platform, quality);
        }).orElse(Component.empty());
    }

    private void setMedia() {
        String url = urlField.getValue().strip();
        perform(new ScreenAction.SetMedia(url.isEmpty() ? MediaRef.NONE : MediaRef.of(url)));
    }

    private void requestShare() {
        String url = urlField.getValue().strip();
        if (url.isEmpty()) {
            showResult(ResultCode.INVALID, "collins.error.url.empty");
            return;
        }
        editing.requestShare(state.id(), MediaRef.of(url)).thenAccept(result -> minecraft.execute(() -> {
            showResult(result.code(), result.messageKey());
            if (result.code() == ResultCode.OK) {
                message = Component.translatable("collins.share.sent");
            }
        }));
    }

    private void togglePause() {
        perform(state.timeline().paused() ? new ScreenAction.Play() : new ScreenAction.Pause());
    }

    private void seekBy(long deltaMs) {
        perform(new ScreenAction.Seek(Math.max(0, state.timeline().positionAt(editing.nowMs()) + deltaMs)));
    }

    private void cycleMode() {
        PlaybackMode[] modes = PlaybackMode.values();
        perform(new ScreenAction.SetMode(modes[(state.mode().ordinal() + 1) % modes.length]));
    }

    private void cycleFit() {
        FitMode[] fits = FitMode.values();
        ScreenSettings settings = state.settings();
        perform(new ScreenAction.SetSettings(settings.withFit(fits[(settings.fit().ordinal() + 1) % fits.length])));
    }

    private void changeVolume(float delta) {
        ScreenSettings settings = state.settings();
        perform(new ScreenAction.SetSettings(settings.withVolume(Math.round((settings.volume() + delta) * 10) / 10f)));
    }

    private void confirmDelete() {
        GuiAccess.setScreen(new ConfirmDeleteScreen(this, state.name(), () -> perform(new ScreenAction.Delete())));
    }

    private void perform(ScreenAction action) {
        editing.perform(state.id(), state.revision(), action).thenAccept(result -> minecraft.execute(() -> {
            showResult(result.code(), result.messageKey());
            if (action instanceof ScreenAction.Delete && result.code() == ResultCode.OK) {
                onClose();
            } else {
                rebuildWidgets();
            }
        }));
    }

    private void showResult(ResultCode code, String key) {
        messageIsError = code != ResultCode.OK;
        if (code == ResultCode.OK) {
            message = Component.translatable("collins.editor.saved");
        } else if (!key.isEmpty()) {
            message = Component.translatable(key);
        } else {
            message = Component.translatable("collins.error." + code.name().toLowerCase(Locale.ROOT));
        }
    }

    private void invite() {
        CollinsClient.get().ifPresent(client -> {
            message = client.invites().send(state);
            messageIsError = false;
        });
    }

    private Component modeLabel() {
        return Component.translatable("collins.editor.mode", Component.translatable("collins.mode." + state.mode().name().toLowerCase(Locale.ROOT)));
    }

    private Component fitLabel() {
        return Component.translatable("collins.fit." + state.settings().fit().name().toLowerCase(Locale.ROOT));
    }

    private Component loopLabel() {
        return Component.translatable(state.timeline().loop() ? "collins.editor.loop_on" : "collins.editor.loop_off");
    }

    static String formatTime(long ms) {
        long seconds = Math.max(0, ms / 1000);
        long hours = seconds / 3600;
        long minutes = seconds / 60 % 60;
        long secs = seconds % 60;
        return hours > 0 ? "%d:%02d:%02d".formatted(hours, minutes, secs) : "%d:%02d".formatted(minutes, secs);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
