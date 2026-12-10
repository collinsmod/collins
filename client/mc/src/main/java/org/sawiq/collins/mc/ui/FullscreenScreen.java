package org.sawiq.collins.mc.ui;

import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Rectangle;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import org.sawiq.collins.mc.compat.GuiAccess;
import org.sawiq.collins.mc.compat.GuiPicture;
import org.sawiq.collins.mc.compat.ScreenTexture;
import org.sawiq.collins.mc.compat.UiCanvas;
import org.sawiq.collins.mc.playback.ScreenPlayer;
import org.sawiq.collins.mc.ui.kit.BoothScreen;
import org.sawiq.collins.mc.ui.kit.Button;
import org.sawiq.collins.mc.ui.kit.Icon;
import org.sawiq.collins.mc.ui.kit.Timeline;
import org.sawiq.collins.mc.ui.kit.Ui;
import org.sawiq.collins.mc.ui.kit.UiKey;
import org.sawiq.collins.protocol.action.ActionKind;
import org.sawiq.collins.protocol.packet.ResultCode;

/**
 * A screen's video over the whole window. The controls fade out after a moment without mouse movement and come
 * back on any movement or click. The sound follows the player while this is open.
 */
final class FullscreenScreen extends BoothScreen {

    private static final long CONTROLS_SHOWN_MS = 2_500;

    private final ScreenControl control;
    private final Screen parent;
    private Timeline timeline;
    private long lastActivityMs = System.currentTimeMillis();
    private int lastMouseX = -1;
    private int lastMouseY = -1;
    private String error = "";
    private int barTop;
    private int pad;

    FullscreenScreen(ScreenControl control, Screen parent) {
        super(Component.translatable("collins.ui.fullscreen"));
        this.control = control;
        this.parent = parent;
        control.player().ifPresent(player -> player.setFullscreen(true));
    }

    @Override
    protected void layout() {
        pad = px(28);
        int barHeight = px(150);
        barTop = windowHeight - barHeight;
        surface(0, barTop, windowWidth, barHeight);
        int row = windowHeight - pad - px(44);
        add(new Button(() -> "", () -> control.state().timeline().paused() ? Icon.PLAY : Icon.PAUSE, Button.Style.PRIMARY,
                () -> control.togglePause(this::onResult)).round()).at(pad, row, px(44), px(44))
                .setEnabled(control.allows(ActionKind.PLAY));
        timeline = add(new Timeline(control::positionMs, control::durationMs, ms -> control.seekTo(ms, this::onResult)));
        timeline.at(pad, row - px(34), windowWidth - pad * 2, px(20));
        timeline.setEnabled(control.allows(ActionKind.SEEK) && !control.isLive());
        int exitWidth = px(150);
        add(new Button(() -> I18n.get("collins.ui.exit_fullscreen"), () -> Icon.FULLSCREEN, Button.Style.GHOST, this::onClose))
                .at(windowWidth - pad - exitWidth, row + px(2), exitWidth, px(40));
    }

    private boolean controlsVisible() {
        return control.state().timeline().paused() || System.currentTimeMillis() - lastActivityMs < CONTROLS_SHOWN_MS;
    }

    @Override
    protected boolean widgetsShown() {
        return controlsVisible();
    }

    @Override
    protected long repaintIntervalMs() {
        return 100;
    }

    @Override
    protected void drawUnder(UiCanvas canvas) {
        canvas.fill(0, 0, width, height, 0xFF000000);
        control.refresh();
        Optional<ScreenPlayer> player = control.player();
        ScreenTexture texture = player.map(ScreenPlayer::texture).orElse(null);
        if (texture != null && texture.hasPicture()) {
            drawPicture(canvas, texture);
        }
    }

    /** The picture as large as fits, keeping its shape; the window's other parts stay black. */
    private void drawPicture(UiCanvas canvas, ScreenTexture texture) {
        double aspect = (double) texture.width() / texture.height();
        int pictureWidth = width;
        int pictureHeight = (int) Math.round(width / aspect);
        if (pictureHeight > height) {
            pictureHeight = height;
            pictureWidth = (int) Math.round(height * aspect);
        }
        int x = (width - pictureWidth) / 2;
        int y = (height - pictureHeight) / 2;
        GuiPicture.draw(canvas, texture, x, y, x + pictureWidth, y + pictureHeight);
    }

    @Override
    protected void paint(Ui ui) {
        var g = ui.graphics();
        // Past its end point the gradient keeps the end colour, so the lower part is solid enough for text.
        g.setPaint(new GradientPaint(0, barTop, new Color(0, 0, 0, 0), 0, barTop + (windowHeight - barTop) * 0.6f,
                new Color(4, 4, 8, 205)));
        g.fill(new Rectangle(0, barTop, windowWidth, windowHeight - barTop));
        Optional<ScreenPlayer> player = control.player();
        int badgeWidth = StatusBadge.paint(ui, control.state(), player, windowWidth - pad, timeline.y() - px(42));
        ui.text(control.state().name(), ui.font(17, true), Ui.TEXT, pad, timeline.y() - px(42),
                windowWidth - pad * 2 - badgeWidth - px(16));

        Font time = ui.font(13, true);
        int textX = pad + px(58);
        int rowCenter = windowHeight - pad - px(22);
        if (control.isLive()) {
            ui.text(I18n.get("collins.ui.status.live"), time, Ui.DANGER, textX, rowCenter - ui.lineHeight(time) / 2.0, px(120));
        } else {
            String now = Timeline.formatTime(timeline.shownMs());
            String total = control.durationMs() > 0 ? " / " + Timeline.formatTime(control.durationMs()) : "";
            ui.text(now, time, Ui.TEXT, textX, rowCenter - ui.lineHeight(time) / 2.0, px(120));
            ui.text(total, time, Ui.MUTED, textX + ui.textWidth(time, now), rowCenter - ui.lineHeight(time) / 2.0, px(120));
        }
        if (!error.isEmpty()) {
            ui.text(error, ui.font(13, true), Ui.DANGER, textX + px(150), rowCenter - ui.lineHeight(time) / 2.0,
                    windowWidth - textX - px(150) - px(200));
        } else if (player.map(p -> p.texture() == null || !p.texture().hasPicture()).orElse(true)) {
            String key = player.map(p -> p.phase() == ScreenPlayer.Phase.FAILED).orElse(false) ? "failed" : "loading";
            ui.text(I18n.get("collins.ui.status." + key), time, Ui.MUTED, textX + px(150),
                    rowCenter - ui.lineHeight(time) / 2.0, px(200));
        }
    }

    @Override
    protected void pointerMoved() {
        lastActivityMs = System.currentTimeMillis();
    }

    @Override
    protected boolean onMouseDown(double x, double y, int button) {
        boolean wasHidden = !controlsVisible();
        lastActivityMs = System.currentTimeMillis();
        return wasHidden || super.onMouseDown(x, y, button);
    }

    @Override
    protected boolean onScreenKey(UiKey key, boolean shift) {
        lastActivityMs = System.currentTimeMillis();
        switch (key) {
            case SPACE -> runIf(ActionKind.PLAY, () -> control.togglePause(this::onResult));
            case LEFT -> runIf(ActionKind.SEEK, () -> control.seekBy(shift ? -15_000 : -5_000, this::onResult));
            case RIGHT -> runIf(ActionKind.SEEK, () -> control.seekBy(shift ? 15_000 : 5_000, this::onResult));
            case F -> onClose();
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

    private void onResult(ScreenEditing.Result result) {
        error = result.code() == ResultCode.OK ? "" : I18n.get(result.messageKey().isEmpty()
                ? "collins.error." + result.code().name().toLowerCase(Locale.ROOT) : result.messageKey());
        repaint();
    }

    @Override
    protected void onRemoved() {
        control.player().ifPresent(player -> player.setFullscreen(false));
    }

    @Override
    public void onClose() {
        GuiAccess.setScreen(parent);
    }
}
