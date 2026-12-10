package org.sawiq.collins.mc.ui.kit;

import java.awt.Color;
import java.awt.geom.Ellipse2D;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** An on/off switch. */
public final class Toggle extends Widget {

    private final BooleanSupplier value;
    private final Consumer<Boolean> onChange;

    public Toggle(BooleanSupplier value, Consumer<Boolean> onChange) {
        this.value = value;
        this.onChange = onChange;
    }

    @Override
    public void paint(Ui ui, boolean hovered, boolean focused) {
        boolean on = value.getAsBoolean();
        int trackWidth = ui.px(40);
        int trackHeight = ui.px(22);
        double left = x + width - trackWidth;
        double top = y + (height - trackHeight) / 2.0;
        Color track = on ? (hovered ? Ui.ACCENT_HOVER : Ui.ACCENT) : (hovered ? Ui.SURFACE_PRESSED : Ui.SURFACE_HOVER);
        ui.round(left, top, trackWidth, trackHeight, trackHeight / 2.0, enabled ? track : Ui.SURFACE);
        int knob = trackHeight - ui.px(6);
        double knobX = on ? left + trackWidth - knob - ui.px(3) : left + ui.px(3);
        ui.fill(new Ellipse2D.Double(knobX, top + ui.px(3), knob, knob), enabled ? Color.WHITE : Ui.FAINT);
    }

    @Override
    public boolean mouseDown(double px, double py, int button) {
        if (!enabled || button != 0) {
            return false;
        }
        onChange.accept(!value.getAsBoolean());
        return true;
    }
}
