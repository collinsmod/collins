package org.sawiq.collins.mc.ui;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import org.sawiq.collins.client.net.ClientConnection;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.playback.PlaybackMode;
import org.sawiq.collins.domain.screen.FitMode;
import org.sawiq.collins.domain.screen.ScreenSettings;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.compat.GuiAccess;
import org.sawiq.collins.mc.compat.UiCanvas;
import org.sawiq.collins.mc.local.LocalScreens;
import org.sawiq.collins.mc.playback.ScreenPlayer;
import org.sawiq.collins.mc.ui.kit.BoothScreen;
import org.sawiq.collins.mc.ui.kit.Button;
import org.sawiq.collins.mc.ui.kit.Segmented;
import org.sawiq.collins.mc.ui.kit.Slider;
import org.sawiq.collins.mc.ui.kit.TextField;
import org.sawiq.collins.mc.ui.kit.Theme;
import org.sawiq.collins.mc.ui.kit.Timeline;
import org.sawiq.collins.mc.ui.kit.UiKey;
import org.sawiq.collins.mc.ui.kit.Widget;
import org.sawiq.collins.protocol.action.ActionKind;
import org.sawiq.collins.protocol.action.ScreenAction;
import org.sawiq.collins.protocol.model.ScreenState;
import org.sawiq.collins.protocol.packet.ResultCode;
import org.sawiq.collins.protocol.packet.clientbound.ClientboundPackets;

/**
 * Control deck for one screen, opened with Shift + right click.
 *
 * <p>The deck sits at the bottom so the screen itself stays in view while it is being controlled. The server
 * decided which actions this player may use; controls for the rest are disabled. Every change is sent with the
 * revision shown here, so a stale editor gets a conflict instead of overwriting newer edits.
 */
public final class EditorScreen extends BoothScreen {

    private static final int PAD = 10;
    private static final int DECK_HEIGHT = 148;
    private static final long MESSAGE_MS = 5_000;
    private static final long SEEK_STEP_MS = 5_000;
    private static final long SEEK_LONG_STEP_MS = 15_000;

    private final ScreenEditing editing;
    private final Set<ActionKind> allowed;
    private ScreenState state;
    private TextField urlField;
    private Timeline timeline;
    private String message = "";
    private boolean messageIsError;
    private long messageAtMs;
    private int deckX;
    private int deckY;
    private int deckWidth;

    private EditorScreen(ScreenEditing editing, ScreenState state, Set<ActionKind> allowed, String denied) {
        super(Component.translatable("collins.editor.title"));
        this.editing = editing;
        this.state = state;
        this.allowed = Set.copyOf(allowed);
        if (denied != null) {
            showMessage(denied, true);
        }
    }

    /** Editor for a server screen with the actions the server allowed. */
    public static EditorScreen forServer(ClientConnection connection, ClientboundPackets.EditorOpened opened) {
        if (opened.result() != ResultCode.OK || opened.view().isEmpty()) {
            return new EditorScreen(ScreenEditing.server(connection), null, Set.of(),
                    I18n.get("collins.error." + opened.result().name().toLowerCase(Locale.ROOT)));
        }
        var view = opened.view().get();
        return new EditorScreen(ScreenEditing.server(connection), view.screen(), view.allowedActions(), null);
    }

    /** Editor for one of the player's personal screens; everything is allowed. */
    public static EditorScreen forPersonal(LocalScreens screens, ScreenState state) {
        return new EditorScreen(ScreenEditing.local(screens), state, EnumSet.allOf(ActionKind.class), null);
    }

    @Override
    protected void layout() {
        if (state == null) {
            add(new Button(I18n.get("gui.done"), Button.Style.SECONDARY, this::onClose))
                    .at(width / 2 - 50, height / 2 + 12, 100, Theme.CONTROL);
            return;
        }
        deckWidth = Math.min(width - 16, 480);
        deckX = (width - deckWidth) / 2;
        deckY = height - DECK_HEIGHT - 8;
        int left = deckX + PAD;
        int right = deckX + deckWidth - PAD;
        int inner = right - left;

        timeline = add(new Timeline(this::positionMs, this::durationMs, ms -> perform(new ScreenAction.Seek(ms))));
        timeline.at(left + 38, deckY + 30, inner - 76, 10);
        timeline.setEnabled(allowed.contains(ActionKind.SEEK) && !isLive());

        layoutTransport(left, right, deckY + 48);

        urlField = add(new TextField(I18n.get("collins.editor.url_hint"), 2048, url -> setMedia()));
        urlField.at(left, deckY + 74, inner - 86, Theme.CONTROL);
        urlField.setText(state.media().url());
        addShowButton(right - 82, deckY + 74);

        int row = deckY + 100;
        int modeWidth = inner * 11 / 20;
        PlaybackMode[] modes = PlaybackMode.values();
        allowedOnly(add(new Segmented(
                List.of(modes).stream().map(m -> I18n.get("collins.ui.mode." + m.name().toLowerCase(Locale.ROOT))).toList(),
                () -> state.mode().ordinal(), i -> perform(new ScreenAction.SetMode(modes[i]))))
                .at(left, row, modeWidth, Theme.CONTROL), ActionKind.SET_MODE);
        int fitWidth = (inner - modeWidth - 8) * 3 / 5;
        allowedOnly(add(new Button(() -> I18n.get("collins.fit." + state.settings().fit().name().toLowerCase(Locale.ROOT)),
                Button.Style.SECONDARY, this::cycleFit)).at(left + modeWidth + 4, row, fitWidth, Theme.CONTROL), ActionKind.SET_SETTINGS);
        allowedOnly(add(new Button(I18n.get("collins.ui.loop"), Button.Style.SECONDARY,
                () -> perform(new ScreenAction.SetLoop(!state.timeline().loop())))
                .selectedWhen(() -> state.timeline().loop()))
                .at(left + modeWidth + fitWidth + 8, row, right - (left + modeWidth + fitWidth + 8), Theme.CONTROL), ActionKind.SET_LOOP);

        int footer = deckY + 124;
        allowedOnly(add(new Button(I18n.get("collins.editor.delete"), Button.Style.DANGER, this::confirmDelete))
                .at(right - 60, footer, 60, Theme.CONTROL), ActionKind.DELETE);
        add(new Button(I18n.get("collins.ui.settings"), Button.Style.GHOST, () -> GuiAccess.setScreen(new SettingsScreen(this))))
                .at(right - 136, footer, 72, Theme.CONTROL);
        if (editing.isPersonal()) {
            add(new Button(I18n.get("collins.editor.invite"), Button.Style.GHOST, this::invite))
                    .at(right - 212, footer, 72, Theme.CONTROL);
        }
    }

    private void layoutTransport(int left, int right, int row) {
        allowedOnly(add(new Button("-10", Button.Style.SECONDARY, () -> seekBy(-10_000))).at(left, row, 30, Theme.CONTROL),
                ActionKind.SEEK);
        allowedOnly(add(new Button(() -> state.timeline().paused() ? "▶" : "❚❚", Button.Style.PRIMARY, this::togglePause))
                .at(left + 34, row, 42, Theme.CONTROL), ActionKind.PLAY);
        allowedOnly(add(new Button("+10", Button.Style.SECONDARY, () -> seekBy(10_000))).at(left + 80, row, 30, Theme.CONTROL),
                ActionKind.SEEK);
        allowedOnly(add(new Button("■", Button.Style.SECONDARY, () -> perform(new ScreenAction.Stop())))
                .at(left + 114, row, 24, Theme.CONTROL), ActionKind.STOP);
        int sliderWidth = Math.min(160, right - left - 150);
        allowedOnly(add(new Slider(0, ScreenSettings.MAX_VOLUME, 0.05, () -> state.settings().volume(),
                v -> I18n.get("collins.editor.volume", Math.round(v * 100)), this::setVolume))
                .at(right - sliderWidth, row, sliderWidth, Theme.CONTROL), ActionKind.SET_SETTINGS);
    }

    /** "Show" for editors; "Ask to show" for players who may only request a share. */
    private void addShowButton(int x, int y) {
        if (allowed.contains(ActionKind.SET_MEDIA) || !editing.canRequestShare()) {
            allowedOnly(add(new Button(I18n.get("collins.editor.show"), Button.Style.PRIMARY, this::setMedia))
                    .at(x, y, 82, Theme.CONTROL), ActionKind.SET_MEDIA);
            return;
        }
        add(new Button(I18n.get("collins.editor.ask"), Button.Style.PRIMARY, this::requestShare)).at(x, y, 82, Theme.CONTROL);
    }

    private <T extends Widget> T allowedOnly(T widget, ActionKind kind) {
        widget.setEnabled(widget.isEnabled() && allowed.contains(kind));
        return widget;
    }

    @Override
    protected void drawBackdrop(UiCanvas canvas) {
        int from = state == null ? 0 : deckY - 40;
        Theme.fade(canvas, 0, from, width, height, 0x00000000, 0xB0050608);
    }

    @Override
    protected void drawPanels(UiCanvas canvas, int mouseX, int mouseY) {
        if (state == null) {
            Theme.box(canvas, width / 2 - 130, height / 2 - 30, width / 2 + 130, height / 2 + 40, Theme.GRAPHITE);
            String text = font.plainSubstrByWidth(message, 240);
            canvas.text(font, text, (width - font.width(text)) / 2, height / 2 - 10, Theme.DANGER);
            return;
        }
        refreshState();
        Theme.box(canvas, deckX, deckY, deckX + deckWidth, deckY + DECK_HEIGHT, Theme.GRAPHITE);
        int left = deckX + PAD;
        int right = deckX + deckWidth - PAD;

        canvas.text(font, font.plainSubstrByWidth(state.name(), deckWidth / 2), left, deckY + 10, Theme.TEXT);
        drawStatus(canvas, right, deckY + 8);

        int timeY = deckY + 31;
        if (isLive()) {
            canvas.text(font, I18n.get("collins.ui.status.live"), left, timeY, Theme.DANGER);
        } else {
            canvas.text(font, Timeline.formatTime(timeline.shownMs()), left, timeY, Theme.MUTED);
            String total = state.timeline().hasKnownDuration() ? Timeline.formatTime(durationMs()) : "--:--";
            canvas.text(font, total, right - font.width(total), timeY, Theme.MUTED);
        }
        canvas.fill(left, deckY + 95, right, deckY + 96, Theme.LINE);
    }

    @Override
    protected void drawOverlay(UiCanvas canvas, int mouseX, int mouseY) {
        if (state == null) {
            return;
        }
        int left = deckX + PAD;
        int footerY = deckY + 129;
        int room = deckWidth - PAD * 2 - (editing.isPersonal() ? 220 : 144);
        boolean fresh = System.currentTimeMillis() - messageAtMs < MESSAGE_MS && !message.isEmpty();
        String line = fresh ? message : infoLine();
        int color = fresh && messageIsError ? Theme.DANGER : Theme.MUTED;
        canvas.text(font, font.plainSubstrByWidth(line, room), left, footerY, color);
    }

    /** Coloured dot plus word, top right: the state is never told by colour alone. */
    private void drawStatus(UiCanvas canvas, int right, int y) {
        Optional<ScreenPlayer> player = player();
        String key;
        int color;
        if (!state.media().isPresent()) {
            key = "idle";
            color = Theme.FAINT;
        } else if (player.map(p -> p.phase() == ScreenPlayer.Phase.FAILED).orElse(false)) {
            key = "failed";
            color = Theme.DANGER;
        } else if (player.map(ScreenPlayer::isLoading).orElse(false)) {
            key = "loading";
            color = Theme.WARN;
        } else if (state.timeline().paused()) {
            key = "paused";
            color = Theme.MUTED;
        } else {
            key = "playing";
            color = Theme.GOOD;
        }
        String label = I18n.get("collins.ui.status." + key);
        int labelX = right - font.width(label) - 6;
        Theme.box(canvas, labelX - 12, y, right, y + 12, Theme.RAISED);
        canvas.fill(labelX - 7, y + 4, labelX - 3, y + 8, color);
        canvas.text(font, label, labelX, y + 2, Theme.TEXT);
    }

    private String infoLine() {
        Optional<ScreenPlayer> player = player();
        if (player.isPresent() && player.get().phase() == ScreenPlayer.Phase.FAILED) {
            return I18n.get("collins.editor.failed", player.get().error());
        }
        if (!allowed.contains(ActionKind.SET_MEDIA) && !allowed.contains(ActionKind.PLAY)) {
            return I18n.get("collins.ui.read_only");
        }
        String source = player.flatMap(ScreenPlayer::resolved).map(r -> platformName(r.platform())).orElse("");
        int height = player.map(ScreenPlayer::videoHeight).orElse(0);
        if (source.isEmpty()) {
            return I18n.get("collins.ui.shortcuts");
        }
        return height > 0 ? source + " · " + height + "p" : source;
    }

    private static String platformName(String platform) {
        return switch (platform) {
            case "youtube" -> "YouTube";
            case "vk" -> "VK Video";
            case "rutube" -> "RuTube";
            case "twitch" -> "Twitch";
            case "" -> "";
            default -> platform.substring(0, 1).toUpperCase(Locale.ROOT) + platform.substring(1);
        };
    }

    private Optional<ScreenPlayer> player() {
        return CollinsClient.get().flatMap(CollinsClient::playback).flatMap(p -> p.player(state.id()));
    }

    private boolean isLive() {
        return player().flatMap(ScreenPlayer::resolved).map(r -> r.live()).orElse(false);
    }

    private long positionMs() {
        var time = state.timeline();
        long position = time.positionAt(editing.nowMs());
        return time.hasKnownDuration() ? Math.min(position, time.durationMs()) : position;
    }

    private long durationMs() {
        return state.timeline().hasKnownDuration() ? state.timeline().durationMs() : 0;
    }

    private void refreshState() {
        editing.current(state.id()).ifPresent(latest -> {
            if (latest.revision() > state.revision()) {
                state = latest;
            }
        });
    }

    @Override
    protected boolean onScreenKey(UiKey key, boolean shift) {
        if (state == null || isTyping()) {
            return false;
        }
        long step = shift ? SEEK_LONG_STEP_MS : SEEK_STEP_MS;
        switch (key) {
            case SPACE -> runIf(ActionKind.PLAY, this::togglePause);
            case LEFT -> runIf(ActionKind.SEEK, () -> seekBy(-step));
            case RIGHT -> runIf(ActionKind.SEEK, () -> seekBy(step));
            case UP -> runIf(ActionKind.SET_SETTINGS, () -> setVolume(state.settings().volume() + 0.1));
            case DOWN -> runIf(ActionKind.SET_SETTINGS, () -> setVolume(state.settings().volume() - 0.1));
            default -> {
                return false;
            }
        }
        return true;
    }

    private void runIf(ActionKind kind, Runnable action) {
        if (allowed.contains(kind)) {
            action.run();
        }
    }

    private void setMedia() {
        if (!allowed.contains(ActionKind.SET_MEDIA)) {
            requestShare();
            return;
        }
        String url = urlField.text().strip();
        perform(new ScreenAction.SetMedia(url.isEmpty() ? MediaRef.NONE : MediaRef.of(url)));
    }

    private void requestShare() {
        String url = urlField.text().strip();
        if (url.isEmpty()) {
            showMessage(I18n.get("collins.error.url.empty"), true);
            return;
        }
        editing.requestShare(state.id(), MediaRef.of(url)).thenAccept(result -> minecraft.execute(() -> {
            showResult(result.code(), result.messageKey());
            if (result.code() == ResultCode.OK) {
                showMessage(I18n.get("collins.share.sent"), false);
            }
        }));
    }

    private void togglePause() {
        perform(state.timeline().paused() ? new ScreenAction.Play() : new ScreenAction.Pause());
    }

    private void seekBy(long deltaMs) {
        long target = Math.max(0, positionMs() + deltaMs);
        if (state.timeline().hasKnownDuration()) {
            target = Math.min(target, state.timeline().durationMs());
        }
        perform(new ScreenAction.Seek(target));
    }

    private void cycleFit() {
        FitMode[] fits = FitMode.values();
        ScreenSettings settings = state.settings();
        perform(new ScreenAction.SetSettings(settings.withFit(fits[(settings.fit().ordinal() + 1) % fits.length])));
    }

    private void setVolume(double volume) {
        float rounded = Math.round(Math.clamp(volume, 0, ScreenSettings.MAX_VOLUME) * 20) / 20f;
        if (rounded != state.settings().volume()) {
            perform(new ScreenAction.SetSettings(state.settings().withVolume(rounded)));
        }
    }

    private void confirmDelete() {
        GuiAccess.setScreen(new ConfirmDeleteScreen(this, state.name(), () -> perform(new ScreenAction.Delete())));
    }

    private void perform(ScreenAction action) {
        editing.perform(state.id(), state.revision(), action).thenAccept(result -> minecraft.execute(() -> {
            if (action instanceof ScreenAction.Delete && result.code() == ResultCode.OK) {
                onClose();
                return;
            }
            if (result.code() != ResultCode.OK) {
                showResult(result.code(), result.messageKey());
            }
        }));
    }

    private void showResult(ResultCode code, String key) {
        if (code == ResultCode.OK) {
            showMessage(I18n.get("collins.editor.saved"), false);
        } else if (!key.isEmpty()) {
            showMessage(I18n.get(key), true);
        } else {
            showMessage(I18n.get("collins.error." + code.name().toLowerCase(Locale.ROOT)), true);
        }
    }

    private void showMessage(String text, boolean error) {
        message = text;
        messageIsError = error;
        messageAtMs = System.currentTimeMillis();
    }

    private void invite() {
        CollinsClient.get().ifPresent(client -> showMessage(client.invites().send(state).getString(), false));
    }
}
