package org.sawiq.collins.mc.ui.kit;

import java.awt.Color;
import java.awt.Font;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** A rounded button with a label, an icon, or both. Acts on press, which feels quicker with a mouse. */
public final class Button extends Widget {

    public enum Style {
        /** The one main action of an area: filled with the accent. */
        PRIMARY,
        SECONDARY,
        /** No fill until hovered. */
        GHOST,
        /** Destructive: red text, red tint on hover. */
        DANGER,
        /** Destructive and confirmed: filled red. */
        DANGER_FILLED
    }

    private final Supplier<String> label;
    private final Supplier<Icon> icon;
    private final Style style;
    private final Runnable action;
    private BooleanSupplier selected = () -> false;
    private boolean round;

    public Button(Supplier<String> label, Supplier<Icon> icon, Style style, Runnable action) {
        this.label = label;
        this.icon = icon;
        this.style = style;
        this.action = action;
    }

    public static Button text(String label, Style style, Runnable action) {
        return new Button(() -> label, () -> null, style, action);
    }

    public static Button icon(Icon icon, Style style, Runnable action) {
        return new Button(() -> "", () -> icon, style, action);
    }

    /** Tinted with the accent while {@code value} holds, for toggles. */
    public Button selectedWhen(BooleanSupplier value) {
        selected = value;
        return this;
    }

    /** Fully round ends, for the main transport button. */
    public Button round() {
        round = true;
        return this;
    }

    @Override
    public void paint(Ui ui, boolean hovered, boolean focused) {
        boolean on = selected.getAsBoolean();
        boolean hover = enabled && hovered;
        Color fill = switch (style) {
            case PRIMARY -> enabled ? (hover ? Ui.ACCENT_HOVER : Ui.ACCENT) : Ui.SURFACE;
            case SECONDARY -> on ? Ui.ACCENT_SOFT : hover ? Ui.SURFACE_HOVER : Ui.SURFACE;
            case GHOST -> on ? Ui.ACCENT_SOFT : hover ? Ui.SURFACE_HOVER : null;
            case DANGER -> hover ? Ui.DANGER_SOFT : null;
            case DANGER_FILLED -> hover ? new Color(255, 128, 128) : Ui.DANGER;
        };
        double radius = round ? height / 2.0 : ui.px(8);
        if (fill != null) {
            ui.round(x, y, width, height, radius, fill);
        }
        Color ink;
        if (!enabled) {
            ink = Ui.FAINT;
        } else if (style == Style.PRIMARY) {
            ink = Ui.ON_ACCENT;
        } else if (style == Style.DANGER_FILLED) {
            ink = Color.WHITE;
        } else if (style == Style.DANGER) {
            ink = Ui.DANGER;
        } else if (on) {
            ink = Ui.ACCENT_TEXT;
        } else {
            ink = style == Style.GHOST && !hover ? Ui.MUTED : Ui.TEXT;
        }
        String text = label.get();
        Icon shown = icon.get();
        Font font = ui.font(13.5, true);
        int iconSize = Math.min(height - ui.px(14), ui.px(20));
        if (shown != null && text.isEmpty()) {
            shown.paint(ui, x + (width - iconSize) / 2.0, y + (height - iconSize) / 2.0, iconSize, ink);
            return;
        }
        if (shown == null) {
            ui.centered(text, font, ink, x + ui.px(8), y, width - ui.px(16), height);
            return;
        }
        int gap = ui.px(7);
        int textWidth = Math.min(ui.textWidth(font, text), width - iconSize - gap - ui.px(20));
        double left = x + (width - iconSize - gap - textWidth) / 2.0;
        shown.paint(ui, left, y + (height - iconSize) / 2.0, iconSize, ink);
        ui.centered(text, font, ink, left + iconSize + gap, y, textWidth, height);
    }

    @Override
    public boolean mouseDown(double px, double py, int button) {
        if (!enabled || button != 0) {
            return false;
        }
        action.run();
        return true;
    }
}
