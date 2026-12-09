package org.sawiq.collins.mc.ui.kit;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.minecraft.client.gui.Font;
import org.sawiq.collins.mc.compat.UiCanvas;

/** A flat button. Acts on press, not release, which feels quicker with a mouse. */
public final class Button extends Widget {

    public enum Style {
        /** The one main action of an area: filled with the accent. */
        PRIMARY,
        SECONDARY,
        /** No background until hovered. */
        GHOST,
        /** Destructive; red text, red tint on hover. */
        DANGER
    }

    private final Supplier<String> label;
    private final Runnable action;
    private final Style style;
    private BooleanSupplier selected = () -> false;

    public Button(Supplier<String> label, Style style, Runnable action) {
        this.label = label;
        this.style = style;
        this.action = action;
    }

    public Button(String label, Style style, Runnable action) {
        this(() -> label, style, action);
    }

    /** Shows the button as switched on (accent tint) while {@code value} is true. */
    public Button selectedWhen(BooleanSupplier value) {
        selected = value;
        return this;
    }

    @Override
    public void draw(UiCanvas canvas, Font font, int mouseX, int mouseY, boolean focused) {
        boolean hover = enabled && contains(mouseX, mouseY);
        boolean on = selected.getAsBoolean();
        int background = switch (style) {
            case PRIMARY -> enabled ? (hover ? Theme.ACCENT_HOVER : Theme.ACCENT) : Theme.RAISED;
            case SECONDARY -> on ? Theme.ACCENT_TINT : hover ? Theme.RAISED_HOVER : Theme.RAISED;
            case GHOST -> on ? Theme.ACCENT_TINT : hover ? Theme.RAISED : 0;
            case DANGER -> hover ? Theme.DANGER_TINT : 0;
        };
        if (background != 0) {
            Theme.box(canvas, x, y, x + width, y + height, background);
        }
        int color;
        if (!enabled) {
            color = Theme.FAINT;
        } else if (style == Style.DANGER) {
            color = Theme.DANGER;
        } else if (style == Style.GHOST && !hover && !on) {
            color = Theme.MUTED;
        } else {
            color = Theme.TEXT;
        }
        String text = font.plainSubstrByWidth(label.get(), width - 6);
        canvas.text(font, text, x + (width - font.width(text)) / 2, y + (height - 8) / 2, color);
    }

    @Override
    public boolean mouseDown(double mouseX, double mouseY, int button) {
        if (!enabled || button != 0) {
            return false;
        }
        action.run();
        return true;
    }
}
