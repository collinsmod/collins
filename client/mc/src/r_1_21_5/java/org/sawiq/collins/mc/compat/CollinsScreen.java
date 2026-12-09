package org.sawiq.collins.mc.compat;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.sawiq.collins.mc.ui.kit.UiKey;

/**
 * Base for Collins GUI screens (1.21.5 - 1.21.8). Subclasses draw through {@link UiCanvas} and get input through the
 * {@code on*} hooks, so they never touch the version's own render or input signatures.
 *
 * <p>Up to 1.21.5 {@code Screen.render} draws the background itself, later the game does it before calling
 * render; drawing after {@code super} works for both.
 */
public abstract class CollinsScreen extends Screen {

    protected CollinsScreen(Component title) {
        super(title);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        draw(new UiCanvas(graphics), mouseX, mouseY);
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        drawBackdrop(new UiCanvas(graphics));
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        return onMouseDown(x, y, button) || super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        return onMouseUp(x, y, button) || super.mouseReleased(x, y, button);
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dragX, double dragY) {
        return onMouseDrag(x, y, button) || super.mouseDragged(x, y, button, dragX, dragY);
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        return onKey(UiKey.of(key, hasControlDown()), hasShiftDown()) || super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char character, int modifiers) {
        return onChar(character) || super.charTyped(character, modifiers);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        return onScroll(x, y, scrollY) || super.mouseScrolled(x, y, scrollX, scrollY);
    }

    /** Draws the whole screen over the world; Collins screens use no vanilla widgets. */
    protected abstract void draw(UiCanvas canvas, int mouseX, int mouseY);

    /** What lies between the world and the screen; nothing by default, so the world stays visible. */
    protected void drawBackdrop(UiCanvas canvas) {
    }

    protected boolean onMouseDown(double x, double y, int button) {
        return false;
    }

    protected boolean onMouseUp(double x, double y, int button) {
        return false;
    }

    protected boolean onMouseDrag(double x, double y, int button) {
        return false;
    }

    /** @param amount positive when scrolling up */
    protected boolean onScroll(double x, double y, double amount) {
        return false;
    }

    protected boolean onKey(UiKey key, boolean shift) {
        return false;
    }

    protected boolean onChar(int codepoint) {
        return false;
    }
}
