package org.sawiq.collins.mc.ui;

import java.awt.Color;
import java.awt.Font;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import org.sawiq.collins.client.net.ClientConnection;
import org.sawiq.collins.client.resolve.LocalFiles;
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
import org.sawiq.collins.mc.ui.kit.Icon;
import org.sawiq.collins.mc.ui.kit.Segmented;
import org.sawiq.collins.mc.ui.kit.Slider;
import org.sawiq.collins.mc.ui.kit.TextField;
import org.sawiq.collins.mc.ui.kit.Timeline;
import org.sawiq.collins.mc.ui.kit.Ui;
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
    private long shownRevision = -1;
    private int deckX;
    private int deckY;
    private int deckWidth;
    private int deckHeight;
    private int pad;
    private int footerY;
    private int footerTextRoom;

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
            layoutDenied();
            return;
        }
        pad = px(22);
        deckWidth = Math.min(windowWidth - px(32), px(760));
        deckHeight = px(334);
        deckX = (windowWidth - deckWidth) / 2;
        deckY = windowHeight - deckHeight - px(20);
        surface(deckX - px(30), deckY - px(120), deckWidth + px(60), deckHeight + px(150));
        int left = deckX + pad;
        int right = deckX + deckWidth - pad;
        int inner = right - left;

        int timeRoom = px(58);
        int row = deckY + pad + px(58);
        timeline = add(new Timeline(control::positionMs, control::durationMs, ms -> control.seekTo(ms, this::onResult)));
        timeline.at(left + timeRoom, row, inner - timeRoom * 2, px(20));
        timeline.setEnabled(control.allows(ActionKind.SEEK) && !control.isLive());

        row += px(32);
        layoutTransport(left, right, row);

        row += px(62);
        int showWidth = px(132);
        boolean files = control.editing().isPersonal();
        int fileRoom = files ? px(50) : 0;
        String hint = files ? "collins.editor.url_or_file_hint" : "collins.editor.url_hint";
        urlField = add(new TextField(I18n.get(hint), 2048, url -> setMedia()));
        urlField.at(left, row, inner - showWidth - px(10) - fileRoom, px(40));
        urlField.setText(LocalFiles.shown(state().media().url()));
        if (files) {
            allowedOnly(add(Button.icon(Icon.FOLDER, Button.Style.SECONDARY,
                    () -> GuiAccess.setScreen(new FilePickerScreen(this, this::showFile))))
                    .at(right - showWidth - px(10) - px(40), row, px(40), px(40)), ActionKind.SET_MEDIA);
        }
        addShowButton(right - showWidth, row, showWidth, px(40));

        row += px(52);
        layoutOptions(left, inner, row);

        footerY = row + px(54);
        layoutFooter(left, right, footerY);
    }

    private void layoutDenied() {
        deckWidth = Math.min(windowWidth - px(32), px(440));
        deckHeight = px(150);
        deckX = (windowWidth - deckWidth) / 2;
        deckY = (windowHeight - deckHeight) / 2;
        surface(deckX - px(30), deckY - px(30), deckWidth + px(60), deckHeight + px(60));
        add(Button.text(I18n.get("gui.done"), Button.Style.SECONDARY, this::onClose))
                .at(deckX + deckWidth - px(22) - px(110), deckY + deckHeight - px(22) - px(38), px(110), px(38));
    }

    private void layoutTransport(int left, int right, int row) {
        int size = px(44);
        int small = px(40);
        int top = row + (size - small) / 2;
        allowedOnly(add(Button.icon(Icon.BACK, Button.Style.GHOST, () -> control.seekBy(-10_000, this::onResult)))
                .at(left, top, small, small), ActionKind.SEEK);
        allowedOnly(add(new Button(() -> "", () -> state().timeline().paused() ? Icon.PLAY : Icon.PAUSE, Button.Style.PRIMARY,
                () -> control.togglePause(this::onResult)).round()).at(left + small + px(8), row, size, size), ActionKind.PLAY);
        allowedOnly(add(Button.icon(Icon.FORWARD, Button.Style.GHOST, () -> control.seekBy(10_000, this::onResult)))
                .at(left + small + size + px(16), top, small, small), ActionKind.SEEK);
        allowedOnly(add(Button.icon(Icon.STOP, Button.Style.GHOST, () -> control.perform(new ScreenAction.Stop(), this::onResult)))
                .at(left + small * 2 + size + px(24), top, small, small), ActionKind.STOP);
        int sliderWidth = Math.min(px(230), right - left - px(260));
        allowedOnly(add(new Slider(0, ScreenSettings.MAX_VOLUME, 0.05, () -> state().settings().volume(),
                v -> Math.round(v * 100) + "%", v -> control.setVolume(v, this::onResult)))
                .at(right - sliderWidth, row, sliderWidth, size), ActionKind.SET_SETTINGS);
    }

    private void layoutOptions(int left, int inner, int row) {
        int height = px(38);
        int gap = px(10);
        int modeWidth = inner * 52 / 100;
        int fitWidth = (inner - modeWidth - gap * 2) / 2;
        PlaybackMode[] modes = PlaybackMode.values();
        allowedOnly(add(new Segmented(
                List.of(modes).stream().map(m -> I18n.get("collins.ui.mode." + m.name().toLowerCase(Locale.ROOT))).toList(),
                () -> state().mode().ordinal(), i -> control.perform(new ScreenAction.SetMode(modes[i]), this::onResult)))
                .at(left, row, modeWidth, height), ActionKind.SET_MODE);
        allowedOnly(add(new Button(() -> I18n.get("collins.fit." + state().settings().fit().name().toLowerCase(Locale.ROOT)),
                () -> Icon.FIT, Button.Style.SECONDARY, () -> control.cycleFit(this::onResult)))
                .at(left + modeWidth + gap, row, fitWidth, height), ActionKind.SET_SETTINGS);
        int loopX = left + modeWidth + fitWidth + gap * 2;
        allowedOnly(add(new Button(() -> I18n.get("collins.ui.loop"), () -> Icon.LOOP, Button.Style.SECONDARY,
                () -> control.perform(new ScreenAction.SetLoop(!state().timeline().loop()), this::onResult))
                .selectedWhen(() -> state().timeline().loop()))
                .at(loopX, row, left + inner - loopX, height), ActionKind.SET_LOOP);
    }

    private void layoutFooter(int left, int right, int row) {
        int height = px(36);
        boolean labels = deckWidth >= px(700);
        record Action(Icon icon, String key, Button.Style style, Runnable run, ActionKind needs) {
        }
        List<Action> actions = new java.util.ArrayList<>();
        if (control.editing().isPersonal()) {
            actions.add(new Action(Icon.INVITE, "collins.editor.invite", Button.Style.GHOST, this::invite, null));
        }
        actions.add(new Action(Icon.FULLSCREEN, "collins.ui.fullscreen", Button.Style.GHOST, this::openFullscreen, null));
        actions.add(new Action(Icon.SETTINGS, "collins.ui.settings", Button.Style.GHOST,
                () -> GuiAccess.setScreen(new SettingsScreen(this)), null));
        actions.add(new Action(Icon.TRASH, "collins.editor.delete", Button.Style.DANGER, this::confirmDelete, ActionKind.DELETE));
        int x = right;
        for (int i = actions.size() - 1; i >= 0; i--) {
            Action action = actions.get(i);
            int width = labels ? px(action.icon() == Icon.FULLSCREEN ? 156 : 124) : height;
            x -= width;
            Button button = labels
                    ? new Button(() -> I18n.get(action.key()), action::icon, action.style(), action.run())
                    : Button.icon(action.icon(), action.style(), action.run());
            add(button).at(x, row, width, height);
            if (action.needs() != null) {
                allowedOnly(button, action.needs());
            }
            x -= px(6);
        }
        footerTextRoom = x - left - px(10);
    }

    /** "Show" for editors; "Ask to show" for players who may only request a share. */
    private void addShowButton(int x, int y, int w, int h) {
        if (control.allows(ActionKind.SET_MEDIA) || !control.editing().canRequestShare()) {
            allowedOnly(add(new Button(() -> I18n.get("collins.editor.show"), () -> Icon.PLAY, Button.Style.PRIMARY, this::setMedia))
                    .at(x, y, w, h), ActionKind.SET_MEDIA);
            return;
        }
        add(new Button(() -> I18n.get("collins.editor.ask"), () -> Icon.LINK, Button.Style.PRIMARY, this::requestShare))
                .at(x, y, w, h);
    }

    private <T extends Widget> T allowedOnly(T widget, ActionKind kind) {
        widget.setEnabled(widget.isEnabled() && control.allows(kind));
        return widget;
    }

    /** Picks up state from the server every frame; the panel is repainted only when it changed. */
    @Override
    protected void drawUnder(UiCanvas canvas) {
        if (control == null) {
            return;
        }
        long revision = control.refresh().revision();
        if (revision != shownRevision) {
            shownRevision = revision;
            repaint();
        }
    }

    @Override
    protected long repaintIntervalMs() {
        boolean moving = control != null && !state().timeline().paused() && state().media().isPresent();
        return moving ? 100 : 250;
    }

    @Override
    protected void paint(Ui ui) {
        ui.panel(deckX, deckY, deckWidth, deckHeight, px(18));
        if (control == null) {
            paintDenied(ui);
            return;
        }
        ScreenState state = state();
        Optional<ScreenPlayer> player = control.player();
        int left = deckX + pad;
        int right = deckX + deckWidth - pad;

        int badgeWidth = StatusBadge.paint(ui, state, player, right, deckY + pad);
        Font title = ui.font(18, true);
        ui.text(state.name(), title, Ui.TEXT, left, deckY + pad - px(2), right - left - badgeWidth - px(16));
        ui.text(infoLine(), ui.font(12.5, false), Ui.MUTED, left, deckY + pad + px(24), right - left - badgeWidth - px(16));

        Font time = ui.font(12.5, true);
        if (control.isLive()) {
            paintLive(ui, left, timeline.y() + timeline.height() / 2);
        } else {
            ui.middle(Timeline.formatTime(timeline.shownMs()), time, Ui.MUTED, left, timeline.y(), timeline.height(), px(56));
            String total = state.timeline().hasKnownDuration() ? Timeline.formatTime(control.durationMs()) : "--:--";
            ui.middle(total, time, Ui.MUTED, right - ui.textWidth(time, total), timeline.y(), timeline.height(), px(56));
        }
        ui.round(left, footerY - px(8), right - left, Math.max(1, px(1)), 0, Ui.DIVIDER);
        player.filter(p -> p.phase() == ScreenPlayer.Phase.FAILED).ifPresent(p -> paintFailure(ui, p));
    }

    private void paintLive(Ui ui, int left, int centerY) {
        Font font = ui.font(11.5, true);
        String live = I18n.get("collins.ui.status.live");
        int width = ui.textWidth(font, live) + px(14);
        int height = px(20);
        ui.round(left, centerY - height / 2.0, width, height, px(5), Ui.DANGER);
        ui.centered(live, font, Color.WHITE, left, centerY - height / 2.0, width, height);
    }

    private void paintDenied(Ui ui) {
        int left = deckX + px(22);
        ui.text(I18n.get("collins.editor.title"), ui.font(17, true), Ui.TEXT, left, deckY + px(22), deckWidth - px(44));
        Font font = ui.font(13.5, false);
        List<String> lines = ui.wrap(message, font, deckWidth - px(44), 2);
        for (int i = 0; i < lines.size(); i++) {
            ui.text(lines.get(i), font, Ui.DANGER, left, deckY + px(54) + i * ui.lineHeight(font), deckWidth - px(44));
        }
    }

    /** The reason a screen cannot play, on a plate just above the deck where it has room to wrap. */
    private void paintFailure(Ui ui, ScreenPlayer player) {
        Font font = ui.font(13, false);
        int textLeft = deckX + pad + px(30);
        List<String> lines = ui.wrap(failureAdvice(player), font, deckX + deckWidth - pad - textLeft, 3);
        int line = ui.lineHeight(font);
        int plateHeight = px(28) + lines.size() * line;
        int top = deckY - plateHeight - px(10);
        ui.panel(deckX, top, deckWidth, plateHeight, px(14));
        ui.round(deckX + pad, top + px(14), px(18), px(18), px(9), Ui.DANGER_SOFT);
        ui.centered("!", ui.font(12, true), Ui.DANGER, deckX + pad, top + px(14), px(18), px(18));
        for (int i = 0; i < lines.size(); i++) {
            ui.text(lines.get(i), font, Ui.TEXT, textLeft, top + px(14) + i * line, deckX + deckWidth - pad - textLeft);
        }
    }

    @Override
    protected void paintOver(Ui ui) {
        if (control == null) {
            return;
        }
        boolean fresh = System.currentTimeMillis() - messageAtMs < MESSAGE_MS && !message.isEmpty();
        String line = fresh ? message : hintLine();
        Color color = fresh ? (messageIsError ? Ui.DANGER : Ui.GOOD) : Ui.FAINT;
        Font font = ui.font(12.5, fresh);
        ui.middle(line, font, color, deckX + pad, footerY, px(36), footerTextRoom);
    }

    private String infoLine() {
        Optional<ScreenPlayer> player = control.player();
        String source = player.flatMap(ScreenPlayer::resolved).map(r -> platformName(r.platform())).orElse("");
        int height = player.map(ScreenPlayer::videoHeight).orElse(0);
        String mode = I18n.get("collins.ui.mode." + state().mode().name().toLowerCase(Locale.ROOT));
        if (source.isEmpty()) {
            return mode;
        }
        return height > 0 ? source + " · " + height + "p · " + mode : source + " · " + mode;
    }

    private String hintLine() {
        if (!control.allows(ActionKind.SET_MEDIA) && !control.allows(ActionKind.PLAY)) {
            return I18n.get("collins.ui.read_only");
        }
        return I18n.get("collins.ui.shortcuts");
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
            case LocalFiles.PLATFORM -> I18n.get("collins.source.file");
            case "direct" -> I18n.get("collins.source.direct");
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
        if (control.editing().isPersonal()) {
            url = LocalFiles.fromInput(url);
        }
        control.perform(new ScreenAction.SetMedia(url.isEmpty() ? MediaRef.NONE : MediaRef.of(url)), this::onResult);
    }

    /** Puts a file picked from this computer on the screen. */
    private void showFile(Path file) {
        urlField.setText(file.toString());
        control.perform(new ScreenAction.SetMedia(new MediaRef(LocalFiles.urlOf(file), file.getFileName().toString())),
                this::onResult);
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
            repaint();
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
        repaint();
    }

    private void invite() {
        CollinsClient.get().ifPresent(client -> showMessage(client.invites().send(state()).getString(), false));
    }
}
