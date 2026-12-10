package org.sawiq.collins.mc.ui.kit;

/**
 * A control on a {@link BoothScreen}. Coordinates are pixels inside the screen's panel; the screen routes mouse
 * input to the widget under the pointer and keys to the focused one, and repaints when something changes.
 */
public abstract class Widget {

    protected int x;
    protected int y;
    protected int width;
    protected int height;
    protected boolean enabled = true;
    /** Where the pointer is, in window pixels; set by the screen before each paint. */
    protected double pointerX = -1;
    protected double pointerY = -1;

    @SuppressWarnings("unchecked")
    public final <T extends Widget> T at(int newX, int newY, int newWidth, int newHeight) {
        x = newX;
        y = newY;
        width = newWidth;
        height = newHeight;
        return (T) this;
    }

    public int x() {
        return x;
    }

    public int y() {
        return y;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public void setEnabled(boolean value) {
        enabled = value;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean contains(double px, double py) {
        return px >= x && px < x + width && py >= y && py < y + height;
    }

    public abstract void paint(Ui ui, boolean hovered, boolean focused);

    /** @return true when the press was taken; the widget then gets the drag and release */
    public boolean mouseDown(double px, double py, int button) {
        return false;
    }

    public void mouseDrag(double px, double py) {
    }

    public void mouseUp(double px, double py) {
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

    /** Whether moving the pointer inside the widget changes its look, not just entering or leaving it. */
    public boolean followsPointer() {
        return false;
    }

    /** Whether the widget changes on its own (a blinking caret, a moving timeline) and needs regular repaints. */
    public boolean animates() {
        return false;
    }
}
