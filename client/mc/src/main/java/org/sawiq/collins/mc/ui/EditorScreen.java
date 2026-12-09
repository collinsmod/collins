package org.sawiq.collins.mc.ui;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import org.sawiq.collins.client.net.ClientConnection;
import org.sawiq.collins.client.resolve.PlaybackProblem;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.playback.PlaybackMode;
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
import org.sawiq.collins.mc.ui.kit.TextWrap;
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

    /** Null when the server refused to open the editor; only the reason is shown then. */
    private final ScreenControl control;
    private TextField urlField;
    private Timeline timeline;
    private String message = "";
    private boolean messageIsError;
    private long messageAtMs;
    private int deckX;
    private int deckY;
    private int deckWidth;

    private EditorScreen(ScreenControl control, String denied) {
        super(Component.translatable("collins.editor.title"));
        this.control = control;
        if (denied != null) {
            showMessage(denied, true);
        }
    }

    /** Editor for a server screen with the actions the server allowed. */
    public static EditorScreen forServer(ClientConnection connection, ClientboundPackets.EditorOpened opened) {
        if (opened.result() != ResultCode.OK || opened.view().isEmpty()) {
            return new EditorScreen(null, I18n.get("collins.error." + opened.result().name().toLowerCase(Locale.ROOT)));
        }
        var view = opened.view().get();
        return new EditorScreen(new ScreenControl(ScreenEditing.server(connection), view.screen(), view.allowedActions()), null);
    }

    /** Editor for one of the player's personal screens; everything is allowed. */
    public static EditorScreen forPersonal(LocalScreens screens, ScreenState state) {
        return new EditorScreen(new ScreenControl(ScreenEditing.local(screens), state, EnumSet.allOf(ActionKind.class)), null);
    }

    private ScreenState state() {
        return control.state();
    }

    @Override
    protected void layout() {
        if (control == null) {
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

        timeline = add(new Timeline(control::positionMs, control::durationMs, ms -> control.seekTo(ms, this::onResult)));
        timeline.at(left + 38, deckY + 30, inner - 76, 10);
        timeline.setEnabled(control.allows(ActionKind.SEEK) && !control.isLive());

        layoutTransport(left, right, deckY + 48);

        urlField = add(new TextField(I18n.get("collins.editor.url_hint"), 2048, url -> setMedia()));
        urlField.at(left, deckY + 74, inner - 86, Theme.CONTROL);
        urlField.setText(state().media().url());
        addShowButton(right - 82, deckY + 74);

        int row = deckY + 100;
        int modeWidth = inner * 11 / 20;
        PlaybackMode[] modes = PlaybackMode.values();
        allowedOnly(add(new Segmented(
                List.of(modes).stream().map(m -> I18n.get("collins.ui.mode." + m.name().toLowerCase(Locale.ROOT))).toList(),
                () -> state().mode().ordinal(), i -> control.perform(new ScreenAction.SetMode(modes[i]), this::onResult)))
                .at(left, row, modeWidth, Theme.CONTROL), ActionKind.SET_MODE);
        int fitWidth = (inner - modeWidth - 8) * 3 / 5;
        allowedOnly(add(new Button(() -> I18n.get("collins.fit." + state().settings().fit().name().toLowerCase(Locale.ROOT)),
                Button.Style.SECONDARY, () -> control.cycleFit(this::onResult)))
                .at(left + modeWidth + 4, row, fitWidth, Theme.CONTROL), ActionKind.SET_SETTINGS);
        allowedOnly(add(new Button(I18n.get("collins.ui.loop"), Button.Style.SECONDARY,
                () -> control.perform(new ScreenAction.SetLoop(!state().timeline().loop()), this::onResult))
                .selectedWhen(() -> state().timeline().loop()))
                .at(left + modeWidth + fitWidth + 8, row, right - (left + modeWidth + fitWidth + 8), Theme.CONTROL), ActionKind.SET_LOOP);

        layoutFooter(right, deckY + 124);
    }

    private void layoutTransport(int left, int right, int row) {
        allowedOnly(add(new Button("-10", Button.Style.SECONDARY, () -> control.seekBy(-10_000, this::onResult)))
                .at(left, row, 30, Theme.CONTROL), ActionKind.SEEK);
        allowedOnly(add(new Button(() -> state().timeline().paused() ? "▶" : "❚❚", Button.Style.PRIMARY,
                () -> control.togglePause(this::onResult))).at(left + 34, row, 42, Theme.CONTROL), ActionKind.PLAY);
        allowedOnly(add(new Button("+10", Button.Style.SECONDARY, () -> control.seekBy(10_000, this::onResult)))
                .at(left + 80, row, 30, Theme.CONTROL), ActionKind.SEEK);
        allowedOnly(add(new Button("■", Button.Style.SECONDARY, () -> control.perform(new ScreenAction.Stop(), this::onResult)))
                .at(left + 114, row, 24, Theme.CONTROL), ActionKind.STOP);
        int sliderWidth = Math.min(160, right - left - 150);
        allowedOnly(add(new Slider(0, ScreenSettings.MAX_VOLUME, 0.05, () -> state().settings().volume(),
                v -> I18n.get("collins.editor.volume", Math.round(v * 100)), v -> control.setVolume(v, this::onResult)))
                .at(right - sliderWidth, row, sliderWidth, Theme.CONTROL), ActionKind.SET_SETTINGS);
    }

    private void layoutFooter(int right, int row) {
        allowedOnly(add(new Button(I18n.get("collins.editor.delete"), Button.Style.DANGER, this::confirmDelete))
                .at(right - 60, row, 60, Theme.CONTROL), ActionKind.DELETE);
        add(new Button(I18n.get("collins.ui.settings"), Button.Style.GHOST, () -> GuiAccess.setScreen(new SettingsScreen(this))))
                .at(right - 136, row, 72, Theme.CONTROL);
        add(new Button(I18n.get("collins.ui.fullscreen"), Button.Style.GHOST, this::openFullscreen))
                .at(right - 212, row, 72, Theme.CONTROL);
        if (control.editing().isPersonal()) {
            add(new Button(I18n.get("collins.editor.invite"), Button.Style.GHOST, this::invite))
                    .at(right - 288, row, 72, Theme.CONTROL);
        }
    }

    /** "Show" for editors; "Ask to show" for players who may only request a share. */
    private void addShowButton(int x, int y) {
        if (control.allows(ActionKind.SET_MEDIA) || !control.editing().canRequestShare()) {
            allowedOnly(add(new Button(I18n.get("collins.editor.show"), Button.Style.PRIMARY, this::setMedia))
                    .at(x, y, 82, Theme.CONTROL), ActionKind.SET_MEDIA);
            return;
        }
        add(new Button(I18n.get("collins.editor.ask"), Button.Style.PRIMARY, this::requestShare)).at(x, y, 82, Theme.CONTROL);
    }

    private <T extends Widget> T allowedOnly(T widget, ActionKind kind) {
        widget.setEnabled(widget.isEnabled() && control.allows(kind));
        return widget;
    }

    @Override
    protected void drawBackdrop(UiCanvas canvas) {
        int from = control == null ? 0 : deckY - 40;
        Theme.fade(canvas, 0, from, width, height, 0x00000000, 0xB0050608);
    }

    @Override
    protected void drawPanels(UiCanvas canvas, int mouseX, int mouseY) {
        if (control == null) {
            Theme.box(canvas, width / 2 - 130, height / 2 - 30, width / 2 + 130, height / 2 + 40, Theme.GRAPHITE);
            String text = font.plainSubstrByWidth(message, 240);
            canvas.text(font, text, (width - font.width(text)) / 2, height / 2 - 10, Theme.DANGER);
            return;
        }
        ScreenState state = control.refresh();
        Theme.box(canvas, deckX, deckY, deckX + deckWidth, deckY + DECK_HEIGHT, Theme.GRAPHITE);
        int left = deckX + PAD;
        int right = deckX + deckWidth - PAD;

        canvas.text(font, font.plainSubstrByWidth(state.name(), deckWidth / 2), left, deckY + 10, Theme.TEXT);
        StatusBadge.draw(canvas, font, control, right, deckY + 8);

        int timeY = deckY + 31;
        if (control.isLive()) {
            canvas.text(font, I18n.get("collins.ui.status.live"), left, timeY, Theme.DANGER);
        } else {
            canvas.text(font, Timeline.formatTime(timeline.shownMs()), left, timeY, Theme.MUTED);
            String total = state.timeline().hasKnownDuration() ? Timeline.formatTime(control.durationMs()) : "--:--";
            canvas.text(font, total, right - font.width(total), timeY, Theme.MUTED);
        }
        canvas.fill(left, deckY + 95, right, deckY + 96, Theme.LINE);
        control.player().filter(p -> p.phase() == ScreenPlayer.Phase.FAILED).ifPresent(p -> drawFailure(canvas, p));
    }

    /** The reason a screen cannot play, in a plate just above the deck where it has room to wrap. */
    private void drawFailure(UiCanvas canvas, ScreenPlayer player) {
        List<String> lines = TextWrap.lines(font, failureAdvice(player), deckWidth - PAD * 2 - 10, 3);
        int plateHeight = 10 + lines.size() * 10;
        int top = deckY - plateHeight - 6;
        Theme.box(canvas, deckX, top, deckX + deckWidth, deckY - 6, Theme.GRAPHITE);
        canvas.fill(deckX + PAD, top + 7, deckX + PAD + 4, top + 11, Theme.DANGER);
        for (int i = 0; i < lines.size(); i++) {
            canvas.text(font, lines.get(i), deckX + PAD + 10, top + 6 + i * 10, Theme.TEXT);
        }
    }

    @Override
    protected void drawOverlay(UiCanvas canvas, int mouseX, int mouseY) {
        if (control == null) {
            return;
        }
        int left = deckX + PAD;
        int room = deckWidth - PAD * 2 - (control.editing().isPersonal() ? 296 : 220);
        boolean fresh = System.currentTimeMillis() - messageAtMs < MESSAGE_MS && !message.isEmpty();
        String line = fresh ? message : infoLine();
        int color = fresh && messageIsError ? Theme.DANGER : Theme.MUTED;
        canvas.text(font, font.plainSubstrByWidth(line, room), left, deckY + 129, color);
    }

    private String infoLine() {
        Optional<ScreenPlayer> player = control.player();
        if (!control.allows(ActionKind.SET_MEDIA) && !control.allows(ActionKind.PLAY)) {
            return I18n.get("collins.ui.read_only");
        }
        String source = player.flatMap(ScreenPlayer::resolved).map(r -> platformName(r.platform())).orElse("");
        int height = player.map(ScreenPlayer::videoHeight).orElse(0);
        if (source.isEmpty()) {
            return I18n.get("collins.ui.shortcuts");
        }
        return height > 0 ? source + " · " + height + "p" : source;
    }

    /** The failure in words a player can act on; the raw error only where nothing better is known. */
    private static String failureAdvice(ScreenPlayer player) {
        PlaybackProblem problem = player.problem();
        if (problem.proxyMayHelp(player.failedPlatform())) {
            return I18n.get("collins.problem.proxy", platformName(player.failedPlatform()));
        }
        return switch (problem) {
            case UNAVAILABLE -> I18n.get("collins.problem.unavailable", player.error());
            case UNREACHABLE -> I18n.get("collins.problem.unreachable");
            case REFUSED, OTHER -> I18n.get("collins.editor.failed", player.error());
        };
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

    @Override
    protected boolean onScreenKey(UiKey key, boolean shift) {
        if (control == null || isTyping()) {
            return false;
        }
        long step = shift ? SEEK_LONG_STEP_MS : SEEK_STEP_MS;
        switch (key) {
            case SPACE -> runIf(ActionKind.PLAY, () -> control.togglePause(this::onResult));
            case LEFT -> runIf(ActionKind.SEEK, () -> control.seekBy(-step, this::onResult));
            case RIGHT -> runIf(ActionKind.SEEK, () -> control.seekBy(step, this::onResult));
            case UP -> runIf(ActionKind.SET_SETTINGS, () -> control.setVolume(state().settings().volume() + 0.1, this::onResult));
            case DOWN -> runIf(ActionKind.SET_SETTINGS, () -> control.setVolume(state().settings().volume() - 0.1, this::onResult));
            case F -> openFullscreen();
            default -> {
                return false;
            }
        }
        return true;
    }

    private void runIf(ActionKind kind, Runnable action) {
        if (control.allows(kind)) {
            action.run();
        }
    }

    private void openFullscreen() {
        GuiAccess.setScreen(new FullscreenScreen(control, this));
    }

    private void setMedia() {
        if (!control.allows(ActionKind.SET_MEDIA)) {
            requestShare();
            return;
        }
        String url = urlField.text().strip();
        control.perform(new ScreenAction.SetMedia(url.isEmpty() ? MediaRef.NONE : MediaRef.of(url)), this::onResult);
    }

    private void requestShare() {
        String url = urlField.text().strip();
        if (url.isEmpty()) {
            showMessage(I18n.get("collins.error.url.empty"), true);
            return;
        }
        control.editing().requestShare(state().id(), MediaRef.of(url)).thenAccept(result -> minecraft.execute(() -> {
            if (result.code() == ResultCode.OK) {
                showMessage(I18n.get("collins.share.sent"), false);
            } else {
                onResult(result);
            }
        }));
    }

    private void confirmDelete() {
        GuiAccess.setScreen(new ConfirmDeleteScreen(this, state().name(), () -> control.perform(new ScreenAction.Delete(), result -> {
            if (result.code() == ResultCode.OK) {
                onClose();
            } else {
                onResult(result);
            }
        })));
    }

    /** Successful actions speak for themselves on the screen; only refusals are shown. */
    private void onResult(ScreenEditing.Result result) {
        if (result.code() == ResultCode.OK) {
            return;
        }
        String key = result.messageKey().isEmpty()
                ? "collins.error." + result.code().name().toLowerCase(Locale.ROOT) : result.messageKey();
        showMessage(I18n.get(key), true);
    }

    private void showMessage(String text, boolean error) {
        message = text;
        messageIsError = error;
        messageAtMs = System.currentTimeMillis();
    }

    private void invite() {
        CollinsClient.get().ifPresent(client -> showMessage(client.invites().send(state()).getString(), false));
    }
}
