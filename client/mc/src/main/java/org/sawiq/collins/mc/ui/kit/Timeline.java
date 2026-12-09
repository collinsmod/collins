package org.sawiq.collins.mc.ui.kit;

import java.util.function.LongConsumer;
import java.util.function.LongSupplier;
import net.minecraft.client.gui.Font;
import org.sawiq.collins.mc.compat.UiCanvas;

/**
 * Progress bar of a video that can be scrubbed. While dragging, the knob follows the pointer and the time under
 * it is shown; the seek is sent once on release.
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
    public void draw(UiCanvas canvas, Font font, int mouseX, int mouseY, boolean focused) {
        long duration = durationMs.getAsLong();
        boolean hover = enabled && duration > 0 && contains(mouseX, mouseY);
        int trackY = y + height / 2 - (hover || dragMs >= 0 ? 2 : 1);
        int trackHeight = hover || dragMs >= 0 ? 4 : 2;
        canvas.fill(x, trackY, x + width, trackY + trackHeight, Theme.RAISED_HOVER);
        if (duration <= 0) {
            return;
        }
        double share = Math.clamp((double) shownMs() / duration, 0, 1);
        int knob = x + (int) Math.round(width * share);
        canvas.fill(x, trackY, knob, trackY + trackHeight, enabled ? Theme.ACCENT : Theme.FAINT);
        if (hover || dragMs >= 0) {
            canvas.fill(knob - 1, y + 1, knob + 2, y + height - 1, Theme.TEXT);
            long pointed = dragMs >= 0 ? dragMs : timeAt(mouseX);
            String label = formatTime(pointed);
            int labelX = Math.clamp((dragMs >= 0 ? knob : mouseX) - font.width(label) / 2, x, x + width - font.width(label));
            Theme.box(canvas, labelX - 3, y - 13, labelX + font.width(label) + 3, y - 2, Theme.BOOTH_BLACK);
            canvas.text(font, label, labelX, y - 11, Theme.TEXT);
        }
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
