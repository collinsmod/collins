package org.sawiq.collins.mc.ui;

import java.awt.Font;
import java.util.List;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import org.sawiq.collins.mc.compat.GuiAccess;
import org.sawiq.collins.mc.compat.UiCanvas;
import org.sawiq.collins.mc.ui.kit.BoothScreen;
import org.sawiq.collins.mc.ui.kit.Button;
import org.sawiq.collins.mc.ui.kit.Icon;
import org.sawiq.collins.mc.ui.kit.Ui;
import org.sawiq.collins.mc.ui.kit.UiKey;

/** Asks once more before a screen is deleted, naming the screen. Enter confirms, Esc goes back. */
final class ConfirmDeleteScreen extends BoothScreen {

    private final Screen parent;
    private final String screenName;
    private final Runnable onConfirm;
    private int left;
    private int top;
    private int boxWidth;
    private int boxHeight;

    ConfirmDeleteScreen(Screen parent, String screenName, Runnable onConfirm) {
        super(Component.translatable("collins.editor.delete_title"));
        this.parent = parent;
        this.screenName = screenName;
        this.onConfirm = onConfirm;
    }

    @Override
    protected void layout() {
        boxWidth = Math.min(windowWidth - px(32), px(440));
        boxHeight = px(168);
        left = (windowWidth - boxWidth) / 2;
        top = (windowHeight - boxHeight) / 2;
        surface(left - px(30), top - px(30), boxWidth + px(60), boxHeight + px(60));
        int pad = px(24);
        int buttonHeight = px(40);
        int buttonWidth = px(124);
        int buttonY = top + boxHeight - pad - buttonHeight;
        add(new Button(() -> I18n.get("collins.editor.delete_confirm"), () -> Icon.TRASH, Button.Style.DANGER_FILLED, this::confirm))
                .at(left + boxWidth - pad - buttonWidth, buttonY, buttonWidth, buttonHeight);
        add(Button.text(I18n.get("gui.cancel"), Button.Style.SECONDARY, this::onClose))
                .at(left + boxWidth - pad - buttonWidth * 2 - px(10), buttonY, buttonWidth, buttonHeight);
    }

    @Override
    protected void drawUnder(UiCanvas canvas) {
        canvas.fill(0, 0, width, height, 0x99050608);
    }

    @Override
    protected void paint(Ui ui) {
        ui.panel(left, top, boxWidth, boxHeight, px(18));
        int pad = px(24);
        int iconBox = px(40);
        ui.round(left + pad, top + pad, iconBox, iconBox, px(12), Ui.DANGER_SOFT);
        Icon.TRASH.paint(ui, left + pad + px(9), top + pad + px(9), px(22), Ui.DANGER);
        int textLeft = left + pad + iconBox + px(16);
        int room = left + boxWidth - pad - textLeft;
        ui.text(I18n.get("collins.editor.delete_title"), ui.font(17, true), Ui.TEXT, textLeft, top + pad, room);
        Font body = ui.font(13.5, false);
        List<String> lines = ui.wrap(I18n.get("collins.editor.delete_question", screenName), body, room, 3);
        for (int i = 0; i < lines.size(); i++) {
            ui.text(lines.get(i), body, Ui.MUTED, textLeft, top + pad + px(28) + i * ui.lineHeight(body), room);
        }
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
