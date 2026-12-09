package org.sawiq.collins.mc.ui.kit;

import net.minecraft.client.gui.Font;
import org.sawiq.collins.mc.compat.UiCanvas;

/**
 * A control on a {@link BoothScreen}. Coordinates are GUI pixels; the screen routes input to the widget under
 * the pointer and keyboard input to the focused one.
 */
public abstract class Widget {

    protected int x;
    protected int y;
    protected int width;
    protected int height;
    protected boolean enabled = true;

    public final <T extends Widget> T at(int newX, int newY, int newWidth, int newHeight) {
        x = newX;
        y = newY;
        width = newWidth;
        height = newHeight;
        @SuppressWarnings("unchecked")
        T self = (T) this;
        return self;
    }

    public void setEnabled(boolean value) {
        enabled = value;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean contains(double mouseX, double mouseY) {
        return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
    }

    public abstract void draw(UiCanvas canvas, Font font, int mouseX, int mouseY, boolean focused);

    /** @return true when the press was taken; the widget then gets the drag and release */
    public boolean mouseDown(double mouseX, double mouseY, int button) {
        return false;
    }

    public void mouseDrag(double mouseX, double mouseY) {
    }

    public void mouseUp(double mouseX, double mouseY) {
    }

    /** @param amount positive when scrolling up */
    public boolean scroll(double amount) {
        return false;
    }

    public boolean key(UiKey key, boolean shift) {
        return false;
    }

    public boolean typed(int codepoint) {
        return false;
    }

    /** Whether a click keeps keyboard focus on this widget. */
    public boolean takesFocus() {
        return false;
    }
}
