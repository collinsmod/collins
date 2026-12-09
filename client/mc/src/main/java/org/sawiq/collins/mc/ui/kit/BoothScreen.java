package org.sawiq.collins.mc.ui.kit;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;
import org.sawiq.collins.mc.compat.CollinsScreen;
import org.sawiq.collins.mc.compat.UiCanvas;

/**
 * A Collins screen built from {@link Widget}s: lays them out on every resize, draws them over its own panels and
 * routes input. Keyboard input goes to the focused widget first, then to {@link #onScreenKey}.
 */
public abstract class BoothScreen extends CollinsScreen {

    private final List<Widget> widgets = new ArrayList<>();
    private Widget focused;
    private Widget pressed;

    protected BoothScreen(Component title) {
        super(title);
    }

    @Override
    protected final void init() {
        widgets.clear();
        focused = null;
        pressed = null;
        layout();
    }

    /** Creates and places the widgets for the current {@code width} and {@code height}. */
    protected abstract void layout();

    /** Panels, labels and everything else under the widgets. */
    protected abstract void drawPanels(UiCanvas canvas, int mouseX, int mouseY);

    /** Text and hints over the widgets. */
    protected void drawOverlay(UiCanvas canvas, int mouseX, int mouseY) {
    }

    protected <T extends Widget> T add(T widget) {
        widgets.add(widget);
        return widget;
    }

    protected void focus(Widget widget) {
        focused = widget;
    }

    protected boolean isFocused(Widget widget) {
        return focused == widget;
    }

    @Override
    protected final void draw(UiCanvas canvas, int mouseX, int mouseY) {
        drawPanels(canvas, mouseX, mouseY);
        if (widgetsShown()) {
            for (Widget widget : widgets) {
                widget.draw(canvas, font, mouseX, mouseY, widget == focused);
            }
        }
        drawOverlay(canvas, mouseX, mouseY);
    }

    /** False while the controls are tucked away; hidden widgets neither draw nor take clicks. */
    protected boolean widgetsShown() {
        return true;
    }

    @Override
    protected boolean onMouseDown(double x, double y, int button) {
        if (!widgetsShown()) {
            return false;
        }
        for (int i = widgets.size() - 1; i >= 0; i--) {
            Widget widget = widgets.get(i);
            if (widget.contains(x, y) && widget.mouseDown(x, y, button)) {
                pressed = widget;
                focused = widget.takesFocus() ? widget : null;
                return true;
            }
        }
        focused = null;
        return false;
    }

    @Override
    protected boolean onMouseDrag(double x, double y, int button) {
        if (pressed == null) {
            return false;
        }
        pressed.mouseDrag(x, y);
        return true;
    }

    @Override
    protected boolean onMouseUp(double x, double y, int button) {
        if (pressed == null) {
            return false;
        }
        Widget released = pressed;
        pressed = null;
        released.mouseUp(x, y);
        return true;
    }

    @Override
    protected boolean onScroll(double x, double y, double amount) {
        for (Widget widget : widgets) {
            if (widget.contains(x, y) && widget.scroll(amount)) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected boolean onKey(UiKey key, boolean shift) {
        if (focused != null && focused.key(key, shift)) {
            return true;
        }
        return onScreenKey(key, shift);
    }

    @Override
    protected boolean onChar(int codepoint) {
        return focused != null && focused.typed(codepoint);
    }

    /** Shortcuts of the screen itself; only called when the focused widget did not use the key. */
    protected boolean onScreenKey(UiKey key, boolean shift) {
        return false;
    }

    /** Whether a text field has focus, so plain letter shortcuts must not fire. */
    protected boolean isTyping() {
        return focused instanceof TextField;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
