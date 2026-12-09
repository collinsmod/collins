package org.sawiq.collins.mc.ui;

import java.util.Optional;
import net.minecraft.client.gui.Font;
import net.minecraft.client.resources.language.I18n;
import org.sawiq.collins.mc.compat.UiCanvas;
import org.sawiq.collins.mc.playback.ScreenPlayer;
import org.sawiq.collins.mc.ui.kit.Theme;

/** Coloured dot plus word for a screen's state; the state is never told by colour alone. */
final class StatusBadge {

    private StatusBadge() {
    }

    /** Draws the badge with its right edge at {@code right}. */
    static void draw(UiCanvas canvas, Font font, ScreenControl control, int right, int y) {
        Optional<ScreenPlayer> player = control.player();
        String key;
        int color;
        if (!control.state().media().isPresent()) {
            key = "idle";
            color = Theme.FAINT;
        } else if (player.map(p -> p.phase() == ScreenPlayer.Phase.FAILED).orElse(false)) {
            key = "failed";
            color = Theme.DANGER;
        } else if (player.map(ScreenPlayer::isLoading).orElse(false)) {
            key = "loading";
            color = Theme.WARN;
        } else if (control.state().timeline().paused()) {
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
}
