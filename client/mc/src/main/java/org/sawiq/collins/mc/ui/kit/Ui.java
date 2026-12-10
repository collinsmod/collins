package org.sawiq.collins.mc.ui.kit;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Paint context for Collins panels: palette, fonts and shapes drawn with Java2D at the window's real pixel size,
 * so text and corners are smooth at any GUI scale. Lengths given to the helpers are already in pixels; layouts
 * turn design units into pixels with {@link #px(double)}.
 */
public final class Ui {

    public static final Color PANEL = new Color(16, 19, 17, 252);
    public static final Color PANEL_BORDER = new Color(255, 255, 255, 18);
    public static final Color SURFACE = new Color(255, 255, 255, 14);
    public static final Color SURFACE_HOVER = new Color(255, 255, 255, 28);
    public static final Color SURFACE_PRESSED = new Color(255, 255, 255, 40);
    public static final Color FIELD = new Color(0, 0, 0, 90);
    public static final Color DIVIDER = new Color(255, 255, 255, 16);

    public static final Color TEXT = new Color(240, 243, 240);
    public static final Color MUTED = new Color(152, 162, 154);
    public static final Color FAINT = new Color(94, 104, 97);

    /** The green of the mod icon. Dark ink reads on it better than white. */
    public static final Color ACCENT = new Color(102, 204, 64);
    public static final Color ACCENT_HOVER = new Color(126, 222, 88);
    public static final Color ACCENT_SOFT = new Color(102, 204, 64, 44);
    public static final Color ACCENT_TEXT = new Color(150, 232, 116);
    public static final Color ON_ACCENT = new Color(10, 28, 6);

    public static final Color GOOD = new Color(102, 204, 64);
    public static final Color WARN = new Color(240, 176, 72);
    public static final Color DANGER = new Color(255, 104, 104);
    public static final Color DANGER_SOFT = new Color(255, 104, 104, 40);

    /** First installed family that can show Cyrillic; Java's logical SansSerif is always there. */
    private static final String FAMILY = pickFamily();
    /** A real semibold face where the system has one; Java only fakes bold, it has no semibold of its own. */
    private static final String BOLD_FAMILY = pickBoldFamily();
    private static final Map<Long, Font> FONTS = new ConcurrentHashMap<>();
    private static final Map<Font, Float> CAP_HEIGHTS = new ConcurrentHashMap<>();

    private final Graphics2D g;
    private final double scale;

    public Ui(Graphics2D g, double scale) {
        this.g = g;
        this.scale = scale;
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        // Unhinted fractional advances: hinting snaps glyphs to pixels, text looks blocky and spacing uneven.
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_NORMALIZE);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
    }

    public Graphics2D graphics() {
        return g;
    }

    /** Design units (about one pixel on a 1000 px tall window) to pixels. */
    public int px(double units) {
        return (int) Math.round(units * scale);
    }

    public double scale() {
        return scale;
    }

    /** A font {@code size} design units tall. Fonts are cached by pixel size, so asking every paint is cheap. */
    public Font font(double size, boolean bold) {
        // Whole pixel sizes only: hinting at fractional sizes rounds some advances up, "m" gets a gap after it.
        float pixels = Math.max(8, Math.round(size * scale));
        long key = (long) pixels << 1 | (bold ? 1 : 0);
        return FONTS.computeIfAbsent(key, k -> {
            String family = bold && BOLD_FAMILY != null ? BOLD_FAMILY : FAMILY;
            int style = bold && BOLD_FAMILY == null ? Font.BOLD : Font.PLAIN;
            return new Font(family, style, 1).deriveFont(pixels);
        });
    }

    /** Loads the font list and glyph tables in the background, so the first screen opens without a hitch. */
    public static void warmUp() {
        Thread thread = new Thread(() -> {
            var image = new java.awt.image.BufferedImage(8, 8, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            var g = image.createGraphics();
            Ui ui = new Ui(g, 1);
            ui.textWidth(ui.font(14, true), "Collins Коллинз 0:00");
            ui.textWidth(ui.font(14, false), "Collins Коллинз 0:00");
            g.dispose();
        }, "collins-ui-fonts");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }

    public void fill(Shape shape, Color color) {
        g.setColor(color);
        g.fill(shape);
    }

    public void round(double x, double y, double w, double h, double radius, Color color) {
        fill(new RoundRectangle2D.Double(x, y, w, h, radius * 2, radius * 2), color);
    }

    public void outline(double x, double y, double w, double h, double radius, Color color, double width) {
        g.setColor(color);
        g.setStroke(new BasicStroke((float) width));
        double inset = width / 2;
        g.draw(new RoundRectangle2D.Double(x + inset, y + inset, w - width, h - width, radius * 2, radius * 2));
    }

    /** A floating panel: soft shadow, fill and a faint rim. */
    public void panel(double x, double y, double w, double h, double radius) {
        int spread = px(18);
        for (int i = spread; i > 0; i -= Math.max(1, spread / 9)) {
            int alpha = (int) (34 * (1 - (double) i / spread) * (1 - (double) i / spread));
            round(x - i, y - i + px(4), w + i * 2, h + i * 2, radius + i, new Color(0, 0, 0, alpha));
        }
        round(x, y, w, h, radius, PANEL);
        outline(x, y, w, h, radius, PANEL_BORDER, Math.max(1, px(1)));
    }

    public int textWidth(Font font, String text) {
        return g.getFontMetrics(forText(font, text)).stringWidth(text);
    }

    /** Splits {@code text} into at most {@code maxLines} lines of {@code maxWidth}; the last one is cut if needed. */
    public List<String> wrap(String text, Font font, double maxWidth, int maxLines) {
        FontMetrics metrics = g.getFontMetrics(forText(font, text));
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (metrics.stringWidth(candidate) <= maxWidth || line.isEmpty()) {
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
            kept.set(maxLines - 1, fit(metrics, String.join(" ", lines.subList(maxLines - 1, lines.size())), maxWidth));
            return kept;
        }
        lines.replaceAll(l -> fit(metrics, l, maxWidth));
        return lines;
    }

    /** The UI font when it has every glyph of {@code text}, otherwise Java's SansSerif, which falls back per glyph. */
    private static Font forText(Font font, String text) {
        if (font.canDisplayUpTo(text) < 0) {
            return font;
        }
        boolean bold = font.isBold() || font.getFamily().equals(BOLD_FAMILY);
        return new Font(Font.SANS_SERIF, bold ? Font.BOLD : Font.PLAIN, 1).deriveFont(font.getSize2D());
    }

    /** Draws {@code text} with its top at {@code top}, cut with an ellipsis to fit {@code maxWidth}. */
    public void text(String text, Font font, Color color, double x, double top, double maxWidth) {
        font = forText(font, text);
        FontMetrics metrics = g.getFontMetrics(font);
        String shown = fit(metrics, text, maxWidth);
        g.setFont(font);
        g.setColor(color);
        run(shown, font, x, Math.round(top + metrics.getAscent()));
    }

    /** Draws {@code text} from {@code x}, its capitals centred between {@code top} and {@code top + height}. */
    public void middle(String text, Font font, Color color, double x, double top, double height, double maxWidth) {
        font = forText(font, text);
        FontMetrics metrics = g.getFontMetrics(font);
        g.setFont(font);
        g.setColor(color);
        run(fit(metrics, text, maxWidth), font, x, Math.round(top + (height + capHeight(font)) / 2));
    }

    /** Draws {@code text} centred in the box. */
    public void centered(String text, Font font, Color color, double x, double y, double w, double h) {
        font = forText(font, text);
        FontMetrics metrics = g.getFontMetrics(font);
        String shown = fit(metrics, text, w);
        g.setFont(font);
        g.setColor(color);
        // Centred on the capital letters, not on the line box, which carries descender room and looks low.
        double width = font.getStringBounds(shown, g.getFontRenderContext()).getWidth();
        run(shown, font, x + (w - width) / 2, Math.round(y + (h + capHeight(font)) / 2));
    }

    /**
     * Fills the glyph outlines of {@code text} in the current colour. Unlike drawString this keeps every glyph at its
     * exact fractional position, so spacing stays even at any size. The baseline is kept on a whole pixel, which
     * keeps the horizontal strokes sharp.
     */
    public void run(String text, Font font, double x, double baseline) {
        if (!text.isEmpty()) {
            g.fill(font.createGlyphVector(g.getFontRenderContext(), text).getOutline((float) x, (float) baseline));
        }
    }

    /** Ascent plus descent, without the extra leading. */
    public int lineHeight(Font font) {
        FontMetrics metrics = g.getFontMetrics(font);
        return metrics.getAscent() + metrics.getDescent();
    }

    private float capHeight(Font font) {
        return CAP_HEIGHTS.computeIfAbsent(font, f ->
                (float) f.createGlyphVector(g.getFontRenderContext(), "H").getVisualBounds().getHeight());
    }

    public FontMetrics metrics(Font font) {
        return g.getFontMetrics(font);
    }

    public void withAlpha(float alpha, Runnable paint) {
        var previous = g.getComposite();
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));
        paint.run();
        g.setComposite(previous);
    }

    static String fit(FontMetrics metrics, String text, double maxWidth) {
        if (metrics.stringWidth(text) <= maxWidth) {
            return text;
        }
        String ellipsis = "…";
        int end = text.length();
        while (end > 0 && metrics.stringWidth(text.substring(0, end)) + metrics.stringWidth(ellipsis) > maxWidth) {
            end--;
        }
        return text.substring(0, end).stripTrailing() + ellipsis;
    }

    private static String pickFamily() {
        Set<String> installed = Set.of(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames());
        for (String family : new String[] {"Inter", "Segoe UI", "SF Pro Text", "Helvetica Neue",
                "Noto Sans", "Ubuntu", "Cantarell", "DejaVu Sans"}) {
            if (installed.contains(family) && new Font(family, Font.PLAIN, 12).canDisplay('Ж')) {
                return family;
            }
        }
        return Font.SANS_SERIF;
    }

    private static String pickBoldFamily() {
        Set<String> installed = Set.of(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames());
        for (String suffix : new String[] {" Semibold", " SemiBold", " Medium"}) {
            if (installed.contains(FAMILY + suffix)) {
                return FAMILY + suffix;
            }
        }
        return null;
    }
}
