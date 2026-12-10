package org.sawiq.collins.mc.ui.kit;

import java.awt.Color;
import java.awt.geom.Ellipse2D;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;
import java.util.function.DoubleSupplier;

/**
 * A track with a round knob and its value as text on the right. Dragging previews the value locally;
 * {@code onCommit} runs once on release (or per scroll step), so server settings are not sent for every pixel.
 */
public final class Slider extends Widget {

    private final double min;
    private final double max;
    private final double step;
    private final DoubleSupplier value;
    private final DoubleFunction<String> label;
    private final DoubleConsumer onCommit;
    private double dragValue = Double.NaN;
    /** Track width from the last paint; the value label takes the rest. */
    private int track;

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

    private int trackWidth(Ui ui) {
        return width - labelWidth(ui) - ui.px(10);
    }

    private int labelWidth(Ui ui) {
        return ui.px(78);
    }

    @Override
    public void paint(Ui ui, boolean hovered, boolean focused) {
        track = trackWidth(ui);
        double share = Math.clamp((shown() - min) / (max - min), 0, 1);
        int barHeight = ui.px(4);
        double barY = y + (height - barHeight) / 2.0;
        ui.round(x, barY, track, barHeight, barHeight / 2.0, Ui.SURFACE_HOVER);
        ui.round(x, barY, track * share, barHeight, barHeight / 2.0, enabled ? Ui.ACCENT : Ui.FAINT);
        boolean active = enabled && (hovered || !Double.isNaN(dragValue));
        double knob = ui.px(active ? 14 : 12);
        double knobX = x + track * share - knob / 2;
        ui.fill(new Ellipse2D.Double(knobX, y + (height - knob) / 2, knob, knob), enabled ? Color.WHITE : Ui.FAINT);
        ui.text(label.apply(shown()), ui.font(12.5, true), enabled ? Ui.TEXT : Ui.FAINT,
                x + track + ui.px(10), y + (height - ui.lineHeight(ui.font(12.5, true))) / 2.0, labelWidth(ui));
    }

    @Override
    public boolean mouseDown(double px, double py, int button) {
        if (!enabled || button != 0) {
            return false;
        }
        dragValue = valueAt(px);
        return true;
    }

    @Override
    public void mouseDrag(double px, double py) {
        if (!Double.isNaN(dragValue)) {
            dragValue = valueAt(px);
        }
    }

    @Override
    public void mouseUp(double px, double py) {
        if (!Double.isNaN(dragValue)) {
            double committed = valueAt(px);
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

    private double valueAt(double px) {
        double share = Math.clamp((px - x) / Math.max(1, track), 0, 1);
        return snap(min + share * (max - min));
    }

    private double snap(double raw) {
        double snapped = min + Math.round((raw - min) / step) * step;
        return Math.clamp(snapped, min, max);
    }
}
