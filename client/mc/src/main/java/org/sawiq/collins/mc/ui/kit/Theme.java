package org.sawiq.collins.mc.ui.kit;

import org.sawiq.collins.mc.compat.UiCanvas;

/**
 * Colours and shapes of the Projection Booth look (see DESIGN.md): graphite layers, one indigo accent used
 * only for the main action, focus and selection.
 */
public final class Theme {

    public static final int BOOTH_BLACK = 0xFF0C0D11;
    public static final int GRAPHITE = 0xF2151619;
    public static final int RAISED = 0xFF202229;
    public static final int RAISED_HOVER = 0xFF2B2E37;
    public static final int SUNKEN = 0xFF0F1014;
    public static final int LINE = 0xFF2F323B;

    public static final int TEXT = 0xFFECEAE6;
    public static final int MUTED = 0xFF9C9EA9;
    public static final int FAINT = 0xFF5E6170;

    public static final int ACCENT = 0xFF6E72F5;
    public static final int ACCENT_HOVER = 0xFF8588FF;
    public static final int ACCENT_TINT = 0xFF2C2E5C;

    public static final int DANGER = 0xFFE5574F;
    public static final int DANGER_TINT = 0xFF3D1D20;
    public static final int GOOD = 0xFF4DB884;
    public static final int WARN = 0xFFE6A23C;

    /** Height of buttons, fields and other single-line controls. */
    public static final int CONTROL = 18;

    private Theme() {
    }

    /** A rectangle with its corner pixels cut off, which reads as slightly rounded at GUI scale. */
    public static void box(UiCanvas canvas, int x1, int y1, int x2, int y2, int argb) {
        canvas.fill(x1 + 1, y1, x2 - 1, y2, argb);
        canvas.fill(x1, y1 + 1, x1 + 1, y2 - 1, argb);
        canvas.fill(x2 - 1, y1 + 1, x2, y2 - 1, argb);
    }

    /** One-pixel frame inside the rectangle, with cut corners like {@link #box}. */
    public static void frame(UiCanvas canvas, int x1, int y1, int x2, int y2, int argb) {
        canvas.fill(x1 + 1, y1, x2 - 1, y1 + 1, argb);
        canvas.fill(x1 + 1, y2 - 1, x2 - 1, y2, argb);
        canvas.fill(x1, y1 + 1, x1 + 1, y2 - 1, argb);
        canvas.fill(x2 - 1, y1 + 1, x2, y2 - 1, argb);
    }

    /** Vertical fade drawn in bands; GUI fills have no gradients on every version. */
    public static void fade(UiCanvas canvas, int x1, int y1, int x2, int y2, int topArgb, int bottomArgb) {
        int bands = Math.max(1, Math.min(24, (y2 - y1) / 4));
        for (int i = 0; i < bands; i++) {
            int top = y1 + (y2 - y1) * i / bands;
            int bottom = y1 + (y2 - y1) * (i + 1) / bands;
            canvas.fill(x1, top, x2, bottom, mix(topArgb, bottomArgb, (i + 0.5f) / bands));
        }
    }

    public static int mix(int from, int to, float t) {
        int a = channel(from, to, 24, t);
        int r = channel(from, to, 16, t);
        int g = channel(from, to, 8, t);
        int b = channel(from, to, 0, t);
        return a << 24 | r << 16 | g << 8 | b;
    }

    private static int channel(int from, int to, int shift, float t) {
        int a = from >>> shift & 0xFF;
        int b = to >>> shift & 0xFF;
        return Math.round(a + (b - a) * t);
    }
}
