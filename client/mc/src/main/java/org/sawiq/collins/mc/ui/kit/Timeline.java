package org.sawiq.collins.mc.ui.kit;

import java.awt.Color;
import java.awt.Font;
import java.awt.geom.Ellipse2D;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/**
 * Progress bar of a video that can be scrubbed. Hovering shows the time under the pointer; while dragging the
 * knob follows the pointer and the seek is sent once on release.
 */
public final class Timeline extends Widget {

    private final LongSupplier positionMs;
    private final LongSupplier durationMs;
    private final LongConsumer onSeek;
    private long dragMs = -1;

    public Timeline(LongSupplier positionMs, LongSupplier durationMs, LongConsumer onSeek) {
        this.positionMs = positionMs;
        this.durationMs = durationMs;
        this.onSeek = onSeek;
    }

    /** Where the knob is: the dragged time while scrubbing, the playback position otherwise. */
    public long shownMs() {
        return dragMs >= 0 ? dragMs : positionMs.getAsLong();
    }

    @Override
    public boolean followsPointer() {
        return true;
    }

    @Override
    public void paint(Ui ui, boolean hovered, boolean focused) {
        long duration = durationMs.getAsLong();
        boolean active = enabled && duration > 0 && (hovered || dragMs >= 0);
        int bar = ui.px(active ? 6 : 4);
        double barY = y + (height - bar) / 2.0;
        ui.round(x, barY, width, bar, bar / 2.0, Ui.SURFACE_HOVER);
        if (duration <= 0) {
            return;
        }
        if (active && dragMs < 0) {
            double hoverShare = Math.clamp((pointerX - x) / width, 0, 1);
            ui.round(x, barY, width * hoverShare, bar, bar / 2.0, Ui.SURFACE_PRESSED);
        }
        double share = Math.clamp((double) shownMs() / duration, 0, 1);
        double knobX = x + width * share;
        ui.round(x, barY, knobX - x, bar, bar / 2.0, enabled ? Ui.ACCENT : Ui.FAINT);
        if (!active) {
            return;
        }
        double knob = ui.px(14);
        ui.fill(new Ellipse2D.Double(knobX - knob / 2, y + (height - knob) / 2, knob, knob), Color.WHITE);
        long pointed = dragMs >= 0 ? dragMs : timeAt(pointerX);
        String label = formatTime(pointed);
        Font font = ui.font(12, true);
        int labelWidth = ui.textWidth(font, label) + ui.px(14);
        int labelHeight = ui.px(22);
        double anchor = dragMs >= 0 ? knobX : Math.clamp(pointerX, x, x + width);
        double labelX = Math.clamp(anchor - labelWidth / 2.0, x - ui.px(8), x + width - labelWidth + ui.px(8));
        double labelY = y - labelHeight - ui.px(4);
        ui.round(labelX, labelY, labelWidth, labelHeight, ui.px(6), new Color(8, 8, 12, 235));
        ui.centered(label, font, Ui.TEXT, labelX, labelY, labelWidth, labelHeight);
    }

    @Override
    public boolean mouseDown(double mouseX, double mouseY, int button) {
        if (!enabled || button != 0 || durationMs.getAsLong() <= 0) {
            return false;
        }
        dragMs = timeAt(mouseX);
        return true;
    }

    @Override
    public void mouseDrag(double mouseX, double mouseY) {
        if (dragMs >= 0) {
            dragMs = timeAt(mouseX);
        }
    }

    @Override
    public void mouseUp(double mouseX, double mouseY) {
        if (dragMs >= 0) {
            long target = timeAt(mouseX);
            dragMs = -1;
            onSeek.accept(target);
        }
    }

    private long timeAt(double mouseX) {
        double share = Math.clamp((mouseX - x) / width, 0, 1);
        return Math.round(share * durationMs.getAsLong());
    }

    public static String formatTime(long ms) {
        long seconds = Math.max(0, ms / 1000);
        long hours = seconds / 3600;
        long minutes = seconds / 60 % 60;
        long secs = seconds % 60;
        return hours > 0 ? "%d:%02d:%02d".formatted(hours, minutes, secs) : "%d:%02d".formatted(minutes, secs);
    }
}
