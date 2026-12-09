package org.sawiq.collins.mc.ui.kit;

import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import org.sawiq.collins.mc.compat.UiCanvas;

/**
 * Single-line text input for links and addresses: caret, select-all, clipboard. Enter submits.
 *
 * <p>Selection is all-or-nothing on purpose; links are replaced or pasted whole far more often than edited.
 */
public final class TextField extends Widget {

    private final String placeholder;
    private final int maxLength;
    private final Consumer<String> onSubmit;
    private String text = "";
    private int caret;
    private boolean allSelected;
    private int scroll;

    public TextField(String placeholder, int maxLength, Consumer<String> onSubmit) {
        this.placeholder = placeholder;
        this.maxLength = maxLength;
        this.onSubmit = onSubmit;
    }

    public String text() {
        return text;
    }

    public void setText(String value) {
        text = value.length() > maxLength ? value.substring(0, maxLength) : value;
        caret = text.length();
        allSelected = false;
        scroll = 0;
    }

    @Override
    public boolean takesFocus() {
        return true;
    }

    @Override
    public void draw(UiCanvas canvas, Font font, int mouseX, int mouseY, boolean focused) {
        Theme.box(canvas, x, y, x + width, y + height, Theme.SUNKEN);
        Theme.frame(canvas, x, y, x + width, y + height, focused ? Theme.ACCENT : contains(mouseX, mouseY) ? Theme.LINE : Theme.RAISED);
        int inner = width - 10;
        int textY = y + (height - 8) / 2;
        if (text.isEmpty()) {
            canvas.text(font, font.plainSubstrByWidth(placeholder, inner), x + 5, textY, Theme.FAINT);
        }
        keepCaretVisible(font, inner);
        canvas.clip(x + 4, y + 1, x + width - 4, y + height - 1);
        String visible = text.substring(scroll);
        if (allSelected && !text.isEmpty()) {
            canvas.fill(x + 5, textY - 1, x + 5 + Math.min(inner, font.width(visible)), textY + 9, Theme.ACCENT_TINT);
        }
        canvas.text(font, visible, x + 5, textY, enabled ? Theme.TEXT : Theme.FAINT);
        if (focused && (System.currentTimeMillis() / 530) % 2 == 0) {
            int caretX = x + 5 + font.width(text.substring(scroll, caret));
            canvas.fill(caretX, textY - 1, caretX + 1, textY + 9, Theme.ACCENT);
        }
        canvas.unclip();
    }

    private void keepCaretVisible(Font font, int inner) {
        scroll = Math.min(scroll, caret);
        while (scroll < caret && font.width(text.substring(scroll, caret)) > inner) {
            scroll++;
        }
    }

    @Override
    public boolean mouseDown(double mouseX, double mouseY, int button) {
        if (!enabled) {
            return false;
        }
        Font font = Minecraft.getInstance().font;
        allSelected = false;
        caret = scroll;
        while (caret < text.length() && x + 5 + font.width(text.substring(scroll, caret + 1)) <= mouseX) {
            caret++;
        }
        return true;
    }

    @Override
    public boolean key(UiKey key, boolean shift) {
        switch (key) {
            case ENTER -> onSubmit.accept(text.strip());
            case BACKSPACE -> deleteBefore();
            case DELETE -> deleteAfter();
            case LEFT -> moveCaret(allSelected ? 0 : caret - 1);
            case RIGHT -> moveCaret(allSelected ? text.length() : caret + 1);
            case HOME -> moveCaret(0);
            case END -> moveCaret(text.length());
            case SELECT_ALL -> allSelected = true;
            case COPY -> Minecraft.getInstance().keyboardHandler.setClipboard(text);
            case CUT -> {
                Minecraft.getInstance().keyboardHandler.setClipboard(text);
                setText("");
            }
            case PASTE -> insert(Minecraft.getInstance().keyboardHandler.getClipboard().strip());
            case SPACE, UP, DOWN, F, OTHER -> {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean typed(int codepoint) {
        if (!enabled || Character.isISOControl(codepoint)) {
            return false;
        }
        insert(new String(Character.toChars(codepoint)));
        return true;
    }

    private void insert(String piece) {
        if (allSelected) {
            text = "";
            caret = 0;
            allSelected = false;
        }
        String clean = piece.replaceAll("[\\r\\n\\t]", "");
        int room = maxLength - text.length();
        if (room <= 0 || clean.isEmpty()) {
            return;
        }
        clean = clean.length() > room ? clean.substring(0, room) : clean;
        text = text.substring(0, caret) + clean + text.substring(caret);
        caret += clean.length();
    }

    private void deleteBefore() {
        if (allSelected) {
            setText("");
        } else if (caret > 0) {
            text = text.substring(0, caret - 1) + text.substring(caret);
            caret--;
        }
    }

    private void deleteAfter() {
        if (allSelected) {
            setText("");
        } else if (caret < text.length()) {
            text = text.substring(0, caret) + text.substring(caret + 1);
        }
    }

    private void moveCaret(int position) {
        allSelected = false;
        caret = Math.clamp(position, 0, text.length());
    }
}
