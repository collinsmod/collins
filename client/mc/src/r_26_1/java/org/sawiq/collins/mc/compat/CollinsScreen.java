package org.sawiq.collins.mc.compat;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.sawiq.collins.mc.ui.kit.UiKey;

/**
 * Base for Collins GUI screens (26.1+). Subclasses draw through {@link UiCanvas} and get input through the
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
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        draw(new UiCanvas(graphics), mouseX, mouseY);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        drawBackdrop(new UiCanvas(graphics));
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return onMouseDown(event.x(), event.y(), event.button()) || super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        return onMouseUp(event.x(), event.y(), event.button()) || super.mouseReleased(event);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        return onMouseDrag(event.x(), event.y(), event.button()) || super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        return onKey(UiKey.of(event.key(), event.hasControlDown()), event.hasShiftDown()) || super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        return onChar(event.codepoint()) || super.charTyped(event);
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
