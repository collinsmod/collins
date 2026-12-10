package org.sawiq.collins.mc.ui.kit;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.sawiq.collins.mc.compat.CollinsScreen;
import org.sawiq.collins.mc.compat.GuiPicture;
import org.sawiq.collins.mc.compat.UiCanvas;

/**
 * A Collins screen drawn by Collins itself. Everything inside the {@linkplain #surface(int, int, int, int) surface}
 * is painted with Java2D at the window's own pixel size and shown as one texture, so the look does not depend on
 * the game's GUI scale, font or widget code. Layout and painting use window pixels; {@link #px(double)} turns
 * design units into them.
 *
 * <p>The picture is repainted after input, when the hovered widget changes, and otherwise at most every
 * {@link #repaintIntervalMs()} so clocks and progress bars move, which keeps the cost near zero while idle.
 */
public abstract class BoothScreen extends CollinsScreen {

    private final List<Widget> widgets = new ArrayList<>();
    private final PanelSurface surface = new PanelSurface();
    private Widget focused;
    private Widget pressed;
    private Widget hovered;
    private double guiScale = 1;
    private double unit = 1;
    private int surfaceX;
    private int surfaceY;
    private int surfaceWidth;
    private int surfaceHeight;
    private boolean dirty = true;
    private long paintedAtMs;
    private double pointerX = -1;
    private double pointerY = -1;
    /** Window size in pixels, set before {@link #layout()}. */
    protected int windowWidth;
    protected int windowHeight;

    protected BoothScreen(Component title) {
        super(title);
    }

    @Override
    protected final void init() {
        var window = Minecraft.getInstance().getWindow();
        windowWidth = window.getWidth();
        windowHeight = window.getHeight();
        guiScale = Math.max(1, Math.round((double) windowWidth / Math.max(1, width)));
        unit = Math.clamp(Math.min(windowWidth / 1450.0, windowHeight / 815.0), 0.75, 3.2);
        widgets.clear();
        focused = null;
        pressed = null;
        hovered = null;
        layout();
        repaint();
    }

    /** Creates and places the widgets, in window pixels, and sets the {@linkplain #surface surface}. */
    protected abstract void layout();

    /** Panels, labels and everything else under the widgets, in window pixels. */
    protected abstract void paint(Ui ui);

    /** Text and hints over the widgets. */
    protected void paintOver(Ui ui) {
    }

    /** Game drawing under the panels, in GUI coordinates, such as a video picture. */
    protected void drawUnder(UiCanvas canvas) {
    }

    /** How often an idle screen repaints itself; changes from input repaint at once. */
    protected long repaintIntervalMs() {
        return 250;
    }

    /** Design units to window pixels. A unit is about a pixel on a 1450 x 815 window. */
    protected int px(double units) {
        return (int) Math.round(units * unit);
    }

    /**
     * The window area the panels may paint in. Snapped outwards to whole GUI pixels so the texture lands on the
     * window's own pixel grid and stays sharp.
     */
    protected void surface(int x, int y, int w, int h) {
        int left = (int) Math.floor(Math.max(0, x) / guiScale);
        int top = (int) Math.floor(Math.max(0, y) / guiScale);
        int right = (int) Math.ceil(Math.min(windowWidth, x + w) / guiScale);
        int bottom = (int) Math.ceil(Math.min(windowHeight, y + h) / guiScale);
        surfaceX = (int) (left * guiScale);
        surfaceY = (int) (top * guiScale);
        surfaceWidth = (int) ((right - left) * guiScale);
        surfaceHeight = (int) ((bottom - top) * guiScale);
    }

    /** Called when the pointer moves over the screen. */
    protected void pointerMoved() {
    }

    /** Asks for a repaint on the next frame, after a change input did not cause. */
    protected void repaint() {
        dirty = true;
    }

    /** GUI coordinates of a window pixel, for drawing game content in line with the panels. */
    protected int toGui(double windowPixel) {
        return (int) Math.round(windowPixel / guiScale);
    }

    protected <T extends Widget> T add(T widget) {
        widgets.add(widget);
        return widget;
    }

    protected void focus(Widget widget) {
        focused = widget;
        repaint();
    }

    protected boolean isFocused(Widget widget) {
        return focused == widget;
    }

    /** False while the controls are tucked away; then nothing of the surface is drawn and widgets take no clicks. */
    protected boolean widgetsShown() {
        return true;
    }

    @Override
    protected final void draw(UiCanvas canvas, int mouseX, int mouseY) {
        drawUnder(canvas);
        if (pressed == null) {
            trackPointer(mouseX * guiScale, mouseY * guiScale);
        }
        if (surfaceWidth <= 0 || surfaceHeight <= 0 || !widgetsShown()) {
            dirty = true;
            return;
        }
        long now = System.currentTimeMillis();
        if (dirty || now - paintedAtMs >= repaintInterval()) {
            dirty = false;
            paintedAtMs = now;
            surface.paint(surfaceWidth, surfaceHeight, unit, this::paintAll);
        }
        GuiPicture.draw(canvas, surface.texture(), toGui(surfaceX), toGui(surfaceY),
                toGui(surfaceX + surfaceWidth), toGui(surfaceY + surfaceHeight));
    }

    private long repaintInterval() {
        boolean animating = pressed != null || (focused != null && focused.animates());
        for (Widget widget : widgets) {
            animating |= widget.animates() && widgetsShown();
        }
        return animating ? 33 : repaintIntervalMs();
    }

    private void paintAll(Ui ui) {
        ui.graphics().translate(-surfaceX, -surfaceY);
        paint(ui);
        if (widgetsShown()) {
            for (Widget widget : widgets) {
                widget.pointerX = pointerX;
                widget.pointerY = pointerY;
                widget.paint(ui, widget == hovered || widget == pressed, widget == focused);
            }
        }
        paintOver(ui);
    }

    private void trackPointer(double x, double y) {
        if (x == pointerX && y == pointerY) {
            return;
        }
        boolean first = pointerX < 0;
        pointerX = x;
        pointerY = y;
        if (!first) {
            pointerMoved();
        }
        Widget under = widgetAt(x, y);
        if (under != hovered || (under != null && under.followsPointer())) {
            hovered = under;
            dirty = true;
        }
    }

    private Widget widgetAt(double x, double y) {
        if (!widgetsShown()) {
            return null;
        }
        for (int i = widgets.size() - 1; i >= 0; i--) {
            Widget widget = widgets.get(i);
            if (widget.contains(x, y)) {
                return widget;
            }
        }
        return null;
    }

    @Override
    protected boolean onMouseDown(double x, double y, int button) {
        double px = x * guiScale;
        double py = y * guiScale;
        repaint();
        Widget under = widgetAt(px, py);
        if (under != null && under.mouseDown(px, py, button)) {
            pressed = under;
            focused = under.takesFocus() ? under : null;
            return true;
        }
        focused = null;
        return false;
    }

    @Override
    protected boolean onMouseDrag(double x, double y, int button) {
        if (pressed == null) {
            return false;
        }
        pointerX = x * guiScale;
        pointerY = y * guiScale;
        pressed.mouseDrag(pointerX, pointerY);
        repaint();
        return true;
    }

    @Override
    protected boolean onMouseUp(double x, double y, int button) {
        if (pressed == null) {
            return false;
        }
        Widget released = pressed;
        pressed = null;
        released.mouseUp(x * guiScale, y * guiScale);
        repaint();
        return true;
    }

    @Override
    protected boolean onScroll(double x, double y, double amount) {
        Widget under = widgetAt(x * guiScale, y * guiScale);
        repaint();
        return under != null && under.scroll(amount);
    }

    @Override
    protected boolean onKey(UiKey key, boolean shift) {
        repaint();
        if (focused != null && focused.key(key, shift)) {
            return true;
        }
        return onScreenKey(key, shift);
    }

    @Override
    protected boolean onChar(int codepoint) {
        repaint();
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
    public final void removed() {
        surface.close();
        onRemoved();
    }

    /** Called when the screen is closed or replaced. */
    protected void onRemoved() {
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
