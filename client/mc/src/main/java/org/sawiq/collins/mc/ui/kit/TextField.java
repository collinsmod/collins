package org.sawiq.collins.mc.ui.kit;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Shape;
import java.awt.geom.RoundRectangle2D;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;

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
    /** Measurements from the last paint, for placing the caret on a click. */
    private FontMetrics metrics;
    private int padding;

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
    public void paint(Ui ui, boolean hovered, boolean focused) {
        double radius = ui.px(8);
        ui.round(x, y, width, height, radius, Ui.FIELD);
        var rim = focused ? Ui.ACCENT : hovered && enabled ? Ui.SURFACE_PRESSED : Ui.SURFACE_HOVER;
        ui.outline(x, y, width, height, radius, rim, Math.max(1, ui.px(focused ? 1.6 : 1)));
        Font font = ui.font(13.5, false);
        metrics = ui.metrics(font);
        padding = ui.px(12);
        int inner = width - padding * 2;
        int textTop = (int) Math.round(y + (height - metrics.getAscent() - metrics.getDescent()) / 2.0);
        if (text.isEmpty()) {
            ui.text(placeholder, font, Ui.FAINT, x + padding, textTop, inner);
        }
        keepCaretVisible(inner);
        Shape clip = ui.graphics().getClip();
        ui.graphics().clip(new RoundRectangle2D.Double(x + padding / 2.0, y, width - padding, height, 0, 0));
        String visible = text.substring(scroll);
        if (allSelected && !text.isEmpty()) {
            ui.round(x + padding - ui.px(2), textTop, Math.min(inner, metrics.stringWidth(visible)) + ui.px(4),
                    metrics.getAscent() + metrics.getDescent(), ui.px(3), Ui.ACCENT_SOFT);
        }
        ui.graphics().setFont(font);
        ui.graphics().setColor(enabled ? Ui.TEXT : Ui.FAINT);
        ui.run(visible, font, x + padding, textTop + metrics.getAscent());
        if (focused && (System.currentTimeMillis() / 530) % 2 == 0) {
            double caretX = x + padding + metrics.stringWidth(text.substring(scroll, caret));
            ui.round(caretX, textTop + ui.px(1), Math.max(1, ui.px(1.5)), metrics.getAscent() + metrics.getDescent() - ui.px(2), 0, Ui.ACCENT);
        }
        ui.graphics().setClip(clip);
    }

    private void keepCaretVisible(int inner) {
        scroll = Math.min(scroll, caret);
        while (scroll < caret && metrics.stringWidth(text.substring(scroll, caret)) > inner) {
            scroll++;
        }
    }

    @Override
    public boolean mouseDown(double mouseX, double mouseY, int button) {
        if (!enabled) {
            return false;
        }
        allSelected = false;
        caret = scroll;
        while (metrics != null && caret < text.length()
                && x + padding + metrics.stringWidth(text.substring(scroll, caret + 1)) <= mouseX) {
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
