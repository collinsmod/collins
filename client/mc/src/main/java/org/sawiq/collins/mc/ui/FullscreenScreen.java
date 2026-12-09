package org.sawiq.collins.mc.ui;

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
import org.sawiq.collins.mc.ui.kit.Theme;
import org.sawiq.collins.mc.ui.kit.Timeline;
import org.sawiq.collins.mc.ui.kit.UiKey;
import org.sawiq.collins.protocol.action.ActionKind;
import org.sawiq.collins.protocol.packet.ResultCode;

/**
 * A screen's video over the whole window. The controls fade out after a moment without mouse movement and come
 * back on any movement or click. The sound follows the player while this is open.
 */
final class FullscreenScreen extends BoothScreen {

    private static final long CONTROLS_SHOWN_MS = 2_500;
    private static final int BAR_HEIGHT = 34;

    private final ScreenControl control;
    private final Screen parent;
    private Timeline timeline;
    private long lastActivityMs = System.currentTimeMillis();
    private int lastMouseX = -1;
    private int lastMouseY = -1;
    private String error = "";

    FullscreenScreen(ScreenControl control, Screen parent) {
        super(Component.translatable("collins.ui.fullscreen"));
        this.control = control;
        this.parent = parent;
        control.player().ifPresent(player -> player.setFullscreen(true));
    }

    @Override
    protected void layout() {
        int barY = height - BAR_HEIGHT + 8;
        int left = 12;
        add(new Button(() -> control.state().timeline().paused() ? "▶" : "❚❚", Button.Style.PRIMARY,
                () -> control.togglePause(this::onResult))).at(left, barY, 34, Theme.CONTROL)
                .setEnabled(control.allows(ActionKind.PLAY));
        timeline = add(new Timeline(control::positionMs, control::durationMs, ms -> control.seekTo(ms, this::onResult)));
        timeline.at(left + 86, barY + 4, width - left - 86 - 140, 10);
        timeline.setEnabled(control.allows(ActionKind.SEEK) && !control.isLive());
        add(new Button(I18n.get("collins.ui.exit_fullscreen"), Button.Style.GHOST, this::onClose))
                .at(width - 104, barY, 92, Theme.CONTROL);
    }

    private boolean controlsVisible() {
        return control.state().timeline().paused() || System.currentTimeMillis() - lastActivityMs < CONTROLS_SHOWN_MS;
    }

    @Override
    protected boolean widgetsShown() {
        return controlsVisible();
    }

    @Override
    protected void drawBackdrop(UiCanvas canvas) {
        canvas.fill(0, 0, width, height, Theme.BOOTH_BLACK);
    }

    @Override
    protected void drawPanels(UiCanvas canvas, int mouseX, int mouseY) {
        if (mouseX != lastMouseX || mouseY != lastMouseY) {
            lastMouseX = mouseX;
            lastMouseY = mouseY;
            lastActivityMs = System.currentTimeMillis();
        }
        control.refresh();
        Optional<ScreenPlayer> player = control.player();
        ScreenTexture texture = player.map(ScreenPlayer::texture).orElse(null);
        if (texture != null && texture.hasPicture()) {
            drawPicture(canvas, texture);
        } else {
            String key = player.map(p -> p.phase() == ScreenPlayer.Phase.FAILED).orElse(false) ? "failed" : "loading";
            String text = I18n.get("collins.ui.status." + key);
            canvas.text(font, text, (width - font.width(text)) / 2, height / 2 - 4, Theme.MUTED);
        }
        if (controlsVisible()) {
            Theme.fade(canvas, 0, height - BAR_HEIGHT - 30, width, height, 0x00000000, 0xD0050608);
            Theme.fade(canvas, 0, 0, width, 30, 0xC0050608, 0x00000000);
            canvas.text(font, font.plainSubstrByWidth(control.state().name(), width / 2), 12, 10, Theme.TEXT);
            StatusBadge.draw(canvas, font, control, width - 12, 8);
            int timeY = height - BAR_HEIGHT + 13;
            String time = control.isLive() ? I18n.get("collins.ui.status.live") : Timeline.formatTime(timeline.shownMs());
            canvas.text(font, time, 12 + 40, timeY, control.isLive() ? Theme.DANGER : Theme.MUTED);
            String total = control.durationMs() > 0 ? Timeline.formatTime(control.durationMs()) : "";
            canvas.text(font, total, width - 104 - 8 - font.width(total), timeY, Theme.MUTED);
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
    protected void drawOverlay(UiCanvas canvas, int mouseX, int mouseY) {
        if (!error.isEmpty() && controlsVisible()) {
            canvas.text(font, error, 12, height - BAR_HEIGHT - 6, Theme.DANGER);
        }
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
    }

    @Override
    public void removed() {
        control.player().ifPresent(player -> player.setFullscreen(false));
    }

    @Override
    public void onClose() {
        GuiAccess.setScreen(parent);
    }
}
