package org.sawiq.collins.mc.ui;

import java.awt.Color;
import java.awt.Font;
import java.awt.geom.Ellipse2D;
import java.util.Optional;
import net.minecraft.client.resources.language.I18n;
import org.sawiq.collins.mc.playback.ScreenPlayer;
import org.sawiq.collins.mc.ui.kit.Ui;
import org.sawiq.collins.protocol.model.ScreenState;

/** A pill with a coloured dot and a word for a screen's state; the state is never told by colour alone. */
final class StatusBadge {

    private StatusBadge() {
    }

    /** Paints the badge with its right edge at {@code right} and returns its width. */
    static int paint(Ui ui, ScreenState screen, Optional<ScreenPlayer> player, double right, double y) {
        String key = key(screen, player);
        Color color = color(key);
        String label = I18n.get("collins.ui.status." + key);
        Font font = ui.font(12, true);
        int height = ui.px(24);
        int dot = ui.px(7);
        int width = ui.textWidth(font, label) + dot + ui.px(26);
        double left = right - width;
        ui.round(left, y, width, height, height / 2.0, new Color(color.getRed(), color.getGreen(), color.getBlue(), 34));
        ui.fill(new Ellipse2D.Double(left + ui.px(11), y + (height - dot) / 2.0, dot, dot), color);
        ui.text(label, font, Ui.TEXT, left + ui.px(11) + dot + ui.px(7), y + (height - ui.lineHeight(font)) / 2.0, width);
        return width;
    }

    static String key(ScreenState screen, Optional<ScreenPlayer> player) {
        if (!screen.media().isPresent()) {
            return "idle";
        }
        if (player.map(p -> p.phase() == ScreenPlayer.Phase.FAILED).orElse(false)) {
            return "failed";
        }
        if (player.map(ScreenPlayer::isLoading).orElse(false)) {
            return "loading";
        }
        return screen.timeline().paused() ? "paused" : "playing";
    }

    static Color color(String key) {
        return switch (key) {
            case "failed" -> Ui.DANGER;
            case "loading" -> Ui.WARN;
            case "playing" -> Ui.GOOD;
            case "paused" -> Ui.MUTED;
            default -> Ui.FAINT;
        };
    }
}
