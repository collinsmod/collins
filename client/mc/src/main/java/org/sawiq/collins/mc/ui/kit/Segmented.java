package org.sawiq.collins.mc.ui.kit;

import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/** Mutually exclusive options in one rounded track; the chosen one sits on a raised accent pill. */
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
    public boolean followsPointer() {
        return true;
    }

    @Override
    public void paint(Ui ui, boolean hovered, boolean focused) {
        double radius = ui.px(8);
        ui.round(x, y, width, height, radius, Ui.SURFACE);
        int chosen = selected.getAsInt();
        int inset = ui.px(3);
        for (int i = 0; i < options.size(); i++) {
            int left = segmentLeft(i);
            int right = segmentLeft(i + 1);
            boolean hover = enabled && hovered && pointerX >= left && pointerX < right;
            if (i == chosen) {
                ui.round(left + inset, y + inset, right - left - inset * 2, height - inset * 2, radius - inset,
                        enabled ? Ui.ACCENT_SOFT : Ui.SURFACE_HOVER);
            } else if (hover) {
                ui.round(left + inset, y + inset, right - left - inset * 2, height - inset * 2, radius - inset, Ui.SURFACE);
            }
            var color = !enabled ? Ui.FAINT : i == chosen ? Ui.ACCENT_TEXT : hover ? Ui.TEXT : Ui.MUTED;
            ui.centered(options.get(i), ui.font(13, i == chosen), color, left + ui.px(4), y, right - left - ui.px(8), height);
        }
    }

    private int segmentLeft(int index) {
        return x + width * index / options.size();
    }

    @Override
    public boolean mouseDown(double px, double py, int button) {
        if (!enabled || button != 0) {
            return false;
        }
        for (int i = 0; i < options.size(); i++) {
            if (px < segmentLeft(i + 1)) {
                if (i != selected.getAsInt()) {
                    onSelect.accept(i);
                }
                return true;
            }
        }
        return true;
    }
}
