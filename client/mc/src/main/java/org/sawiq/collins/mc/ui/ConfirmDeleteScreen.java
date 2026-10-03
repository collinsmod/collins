package org.sawiq.collins.mc.ui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Asks once more before a screen is deleted, naming the screen. */
final class ConfirmDeleteScreen extends Screen {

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
    protected void init() {
        addRenderableWidget(Button.builder(Component.translatable("collins.editor.delete_confirm"), b -> {
            minecraft.setScreen(parent);
            onConfirm.run();
        }).bounds(width / 2 - 104, height / 2 + 10, 100, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), b -> minecraft.setScreen(parent))
                .bounds(width / 2 + 4, height / 2 + 10, 100, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, Component.translatable("collins.editor.delete_question", screenName),
                width / 2, height / 2 - 14, 0xFFE6E6EA);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
