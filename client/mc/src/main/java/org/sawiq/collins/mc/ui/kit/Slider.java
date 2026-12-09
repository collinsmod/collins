package org.sawiq.collins.mc.ui.kit;

import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;
import java.util.function.DoubleSupplier;
import net.minecraft.client.gui.Font;
import org.sawiq.collins.mc.compat.UiCanvas;

/**
 * A horizontal value control with its label inside. Dragging previews the value locally; {@code onCommit}
 * runs once on release (or per scroll step), so server-side settings are not sent for every pixel.
 */
public final class Slider extends Widget {

    private final double min;
    private final double max;
    private final double step;
    private final DoubleSupplier value;
    private final DoubleFunction<String> label;
    private final DoubleConsumer onCommit;
    private double dragValue = Double.NaN;

    public Slider(double min, double max, double step, DoubleSupplier value, DoubleFunction<String> label,
                  DoubleConsumer onCommit) {
        this.min = min;
        this.max = max;
        this.step = step;
        this.value = value;
        this.label = label;
        this.onCommit = onCommit;
    }

    private double shown() {
        return Double.isNaN(dragValue) ? value.getAsDouble() : dragValue;
    }

    @Override
    public void draw(UiCanvas canvas, Font font, int mouseX, int mouseY, boolean focused) {
        boolean hover = enabled && (contains(mouseX, mouseY) || !Double.isNaN(dragValue));
        Theme.box(canvas, x, y, x + width, y + height, hover ? Theme.RAISED_HOVER : Theme.RAISED);
        double share = Math.clamp((shown() - min) / (max - min), 0, 1);
        int filled = x + (int) Math.round((width - 2) * share);
        if (filled > x + 1) {
            canvas.fill(x + 1, y + 1, filled + 1, y + height - 1, enabled ? Theme.ACCENT_TINT : Theme.SUNKEN);
        }
        // The knob sits on the bottom edge so it never cuts through the label.
        int knob = Math.clamp(filled - 2, x + 1, x + width - 7);
        canvas.fill(knob, y + height - 3, knob + 6, y + height - 1, enabled ? Theme.ACCENT : Theme.FAINT);
        String text = font.plainSubstrByWidth(label.apply(shown()), width - 6);
        canvas.text(font, text, x + (width - font.width(text)) / 2, y + (height - 8) / 2, enabled ? Theme.TEXT : Theme.FAINT);
    }

    @Override
    public boolean mouseDown(double mouseX, double mouseY, int button) {
        if (!enabled || button != 0) {
            return false;
        }
        dragValue = valueAt(mouseX);
        return true;
    }

    @Override
    public void mouseDrag(double mouseX, double mouseY) {
        if (!Double.isNaN(dragValue)) {
            dragValue = valueAt(mouseX);
        }
    }

    @Override
    public void mouseUp(double mouseX, double mouseY) {
        if (!Double.isNaN(dragValue)) {
            double committed = valueAt(mouseX);
            dragValue = Double.NaN;
            onCommit.accept(committed);
        }
    }

    @Override
    public boolean scroll(double amount) {
        if (!enabled) {
            return false;
        }
        onCommit.accept(snap(value.getAsDouble() + Math.signum(amount) * step));
        return true;
    }

    private double valueAt(double mouseX) {
        double share = Math.clamp((mouseX - x - 1) / (width - 2), 0, 1);
        return snap(min + share * (max - min));
    }

    private double snap(double raw) {
        double snapped = min + Math.round((raw - min) / step) * step;
        return Math.clamp(snapped, min, max);
    }
}
