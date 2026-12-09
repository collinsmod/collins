package org.sawiq.collins.mc.ui.kit;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;

/** Word wrapping for plain strings, which every version's font can measure. */
public final class TextWrap {

    private TextWrap() {
    }

    /** Lines no wider than {@code width}; the last one is cut with an ellipsis past {@code maxLines}. */
    public static List<String> lines(Font font, String text, int width, int maxLines) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (font.width(candidate) <= width || line.isEmpty()) {
                line.setLength(0);
                line.append(candidate);
                continue;
            }
            lines.add(line.toString());
            line.setLength(0);
            line.append(word);
        }
        if (!line.isEmpty()) {
            lines.add(line.toString());
        }
        if (lines.size() > maxLines) {
            List<String> kept = new ArrayList<>(lines.subList(0, maxLines));
            String last = kept.get(maxLines - 1);
            kept.set(maxLines - 1, font.plainSubstrByWidth(last, width - font.width("…")) + "…");
            return kept;
        }
        return lines.stream().map(l -> font.plainSubstrByWidth(l, width)).toList();
    }
}
