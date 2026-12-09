package org.sawiq.collins.mc.ui;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import org.sawiq.collins.mc.compat.GuiAccess;
import org.sawiq.collins.mc.compat.UiCanvas;
import org.sawiq.collins.mc.ui.kit.BoothScreen;
import org.sawiq.collins.mc.ui.kit.Button;
import org.sawiq.collins.mc.ui.kit.Theme;
import org.sawiq.collins.mc.ui.kit.UiKey;

/** Asks once more before a screen is deleted, naming the screen. Enter confirms, Esc goes back. */
final class ConfirmDeleteScreen extends BoothScreen {

    private static final int WIDTH = 240;
    private static final int HEIGHT = 78;

    private final Screen parent;
    private final String screenName;
    private final Runnable onConfirm;

    ConfirmDeleteScreen(Screen parent, String screenName, Runnable onConfirm) {
        super(Component.translatable("collins.editor.delete_title"));
        this.parent = parent;
        this.screenName = screenName;
        this.onConfirm = onConfirm;
    }

    @Override
    protected void layout() {
        int left = (width - WIDTH) / 2;
        int bottom = (height + HEIGHT) / 2 - 10;
        add(new Button(I18n.get("gui.cancel"), Button.Style.SECONDARY, this::onClose))
                .at(left + WIDTH - 178, bottom - Theme.CONTROL, 80, Theme.CONTROL);
        add(new Button(I18n.get("collins.editor.delete_confirm"), Button.Style.DANGER, this::confirm))
                .at(left + WIDTH - 90, bottom - Theme.CONTROL, 80, Theme.CONTROL);
    }

    @Override
    protected void drawBackdrop(UiCanvas canvas) {
        canvas.fill(0, 0, width, height, 0x99050608);
    }

    @Override
    protected void drawPanels(UiCanvas canvas, int mouseX, int mouseY) {
        int left = (width - WIDTH) / 2;
        int top = (height - HEIGHT) / 2;
        Theme.box(canvas, left, top, left + WIDTH, top + HEIGHT, Theme.GRAPHITE);
        canvas.text(font, I18n.get("collins.editor.delete_title"), left + 10, top + 10, Theme.TEXT);
        String question = font.plainSubstrByWidth(I18n.get("collins.editor.delete_question", screenName), WIDTH - 20);
        canvas.text(font, question, left + 10, top + 26, Theme.MUTED);
    }

    private void confirm() {
        GuiAccess.setScreen(parent);
        onConfirm.run();
    }

    @Override
    protected boolean onScreenKey(UiKey key, boolean shift) {
        if (key == UiKey.ENTER) {
            confirm();
            return true;
        }
        return false;
    }

    @Override
    public void onClose() {
        GuiAccess.setScreen(parent);
    }
}
