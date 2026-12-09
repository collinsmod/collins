package org.sawiq.collins.mc.ui.kit;

import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import net.minecraft.client.gui.Font;
import org.sawiq.collins.mc.compat.UiCanvas;

/** A row of mutually exclusive options; the chosen one is tinted and underlined with the accent. */
public final class Segmented extends Widget {

    private final List<String> options;
    private final IntSupplier selected;
    private final IntConsumer onSelect;

    public Segmented(List<String> options, IntSupplier selected, IntConsumer onSelect) {
        this.options = List.copyOf(options);
        this.selected = selected;
        this.onSelect = onSelect;
    }

    @Override
    public void draw(UiCanvas canvas, Font font, int mouseX, int mouseY, boolean focused) {
        Theme.box(canvas, x, y, x + width, y + height, Theme.RAISED);
        int chosen = selected.getAsInt();
        for (int i = 0; i < options.size(); i++) {
            int left = segmentLeft(i);
            int right = segmentLeft(i + 1);
            boolean hover = enabled && mouseX >= left && mouseX < right && contains(mouseX, mouseY);
            if (i == chosen) {
                Theme.box(canvas, left + 1, y + 1, right - 1, y + height - 1, Theme.ACCENT_TINT);
                canvas.fill(left + 3, y + height - 2, right - 3, y + height - 1, enabled ? Theme.ACCENT : Theme.FAINT);
            } else if (hover) {
                Theme.box(canvas, left + 1, y + 1, right - 1, y + height - 1, Theme.RAISED_HOVER);
            }
            int color = !enabled ? Theme.FAINT : i == chosen || hover ? Theme.TEXT : Theme.MUTED;
            String text = font.plainSubstrByWidth(options.get(i), right - left - 4);
            canvas.text(font, text, left + (right - left - font.width(text)) / 2, y + (height - 8) / 2, color);
        }
    }

    private int segmentLeft(int index) {
        return x + width * index / options.size();
    }

    @Override
    public boolean mouseDown(double mouseX, double mouseY, int button) {
        if (!enabled || button != 0) {
            return false;
        }
        for (int i = 0; i < options.size(); i++) {
            if (mouseX < segmentLeft(i + 1)) {
                if (i != selected.getAsInt()) {
                    onSelect.accept(i);
                }
                return true;
            }
        }
        return true;
    }
}
