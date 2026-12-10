package org.sawiq.collins.mc.ui.kit;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

/** Line icons drawn as shapes in a square box, so they stay sharp at any size and need no font or image. */
public enum Icon {
    PLAY, PAUSE, STOP, BACK, FORWARD, VOLUME, MUTED, FULLSCREEN, SETTINGS, CLOSE, LINK, LOOP, TRASH, LIST, INVITE, FIT;

    public void paint(Ui ui, double x, double y, double size, Color color) {
        Graphics2D g = ui.graphics();
        g.setColor(color);
        double u = size / 24.0;
        g.setStroke(new BasicStroke((float) Math.max(1.2, 2 * u), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        switch (this) {
            case PLAY -> {
                Path2D p = new Path2D.Double();
                p.moveTo(x + 7 * u, y + 4.5 * u);
                p.lineTo(x + 19.5 * u, y + 12 * u);
                p.lineTo(x + 7 * u, y + 19.5 * u);
                p.closePath();
                g.fill(p);
            }
            case PAUSE -> {
                g.fill(new RoundRectangle2D.Double(x + 6 * u, y + 5 * u, 4 * u, 14 * u, 2 * u, 2 * u));
                g.fill(new RoundRectangle2D.Double(x + 14 * u, y + 5 * u, 4 * u, 14 * u, 2 * u, 2 * u));
            }
            case STOP -> g.fill(new RoundRectangle2D.Double(x + 6 * u, y + 6 * u, 12 * u, 12 * u, 3 * u, 3 * u));
            case BACK, FORWARD -> {
                boolean back = this == BACK;
                g.draw(new Arc2D.Double(x + 4 * u, y + 4 * u, 16 * u, 16 * u, back ? 100 : 80, back ? 270 : -270, Arc2D.OPEN));
                double tipX = back ? x + 8 * u : x + 16 * u;
                Path2D p = new Path2D.Double();
                p.moveTo(tipX + (back ? 3.5 : -3.5) * u, y + 1.5 * u);
                p.lineTo(tipX, y + 4 * u);
                p.lineTo(tipX + (back ? 3.5 : -3.5) * u, y + 7 * u);
                g.draw(p);
                ui.centered("10", ui.font(8.6 * u / ui.scale(), true), color, x, y + 4 * u, size, 16 * u);
            }
            case VOLUME, MUTED -> {
                Path2D p = new Path2D.Double();
                p.moveTo(x + 3 * u, y + 9 * u);
                p.lineTo(x + 7 * u, y + 9 * u);
                p.lineTo(x + 12 * u, y + 4.5 * u);
                p.lineTo(x + 12 * u, y + 19.5 * u);
                p.lineTo(x + 7 * u, y + 15 * u);
                p.lineTo(x + 3 * u, y + 15 * u);
                p.closePath();
                g.fill(p);
                if (this == VOLUME) {
                    g.draw(new Arc2D.Double(x + 9 * u, y + 7.5 * u, 9 * u, 9 * u, -50, 100, Arc2D.OPEN));
                    g.draw(new Arc2D.Double(x + 9 * u, y + 3.5 * u, 13 * u, 17 * u, -50, 100, Arc2D.OPEN));
                } else {
                    g.draw(new Line2D.Double(x + 15 * u, y + 9 * u, x + 21 * u, y + 15 * u));
                    g.draw(new Line2D.Double(x + 21 * u, y + 9 * u, x + 15 * u, y + 15 * u));
                }
            }
            case FULLSCREEN -> {
                double a = 4 * u;
                double b = 20 * u;
                double k = 6 * u;
                corner(g, x + a, y + a + k, x + a, y + a, x + a + k, y + a);
                corner(g, x + b - k, y + a, x + b, y + a, x + b, y + a + k);
                corner(g, x + b, y + b - k, x + b, y + b, x + b - k, y + b);
                corner(g, x + a + k, y + b, x + a, y + b, x + a, y + b - k);
            }
            case SETTINGS -> {
                double cx = x + 12 * u;
                double cy = y + 12 * u;
                for (int i = 0; i < 8; i++) {
                    double angle = Math.PI * i / 4;
                    g.draw(new Line2D.Double(cx + Math.cos(angle) * 6.5 * u, cy + Math.sin(angle) * 6.5 * u,
                            cx + Math.cos(angle) * 9.5 * u, cy + Math.sin(angle) * 9.5 * u));
                }
                g.draw(new Ellipse2D.Double(cx - 6.5 * u, cy - 6.5 * u, 13 * u, 13 * u));
                g.draw(new Ellipse2D.Double(cx - 2.6 * u, cy - 2.6 * u, 5.2 * u, 5.2 * u));
            }
            case CLOSE -> {
                g.draw(new Line2D.Double(x + 6 * u, y + 6 * u, x + 18 * u, y + 18 * u));
                g.draw(new Line2D.Double(x + 18 * u, y + 6 * u, x + 6 * u, y + 18 * u));
            }
            case LINK -> {
                g.draw(new RoundRectangle2D.Double(x + 3 * u, y + 9 * u, 10 * u, 6 * u, 6 * u, 6 * u));
                g.draw(new RoundRectangle2D.Double(x + 11 * u, y + 9 * u, 10 * u, 6 * u, 6 * u, 6 * u));
            }
            case LOOP -> {
                Path2D p = new Path2D.Double();
                p.moveTo(x + 4 * u, y + 11 * u);
                p.lineTo(x + 4 * u, y + 9 * u);
                p.quadTo(x + 4 * u, y + 6 * u, x + 7 * u, y + 6 * u);
                p.lineTo(x + 19 * u, y + 6 * u);
                p.moveTo(x + 16 * u, y + 3 * u);
                p.lineTo(x + 19 * u, y + 6 * u);
                p.lineTo(x + 16 * u, y + 9 * u);
                p.moveTo(x + 20 * u, y + 13 * u);
                p.lineTo(x + 20 * u, y + 15 * u);
                p.quadTo(x + 20 * u, y + 18 * u, x + 17 * u, y + 18 * u);
                p.lineTo(x + 5 * u, y + 18 * u);
                p.moveTo(x + 8 * u, y + 15 * u);
                p.lineTo(x + 5 * u, y + 18 * u);
                p.lineTo(x + 8 * u, y + 21 * u);
                g.draw(p);
            }
            case TRASH -> {
                g.draw(new Line2D.Double(x + 4 * u, y + 7 * u, x + 20 * u, y + 7 * u));
                g.draw(new Line2D.Double(x + 9.5 * u, y + 4 * u, x + 14.5 * u, y + 4 * u));
                Path2D p = new Path2D.Double();
                p.moveTo(x + 6.5 * u, y + 7 * u);
                p.lineTo(x + 7.5 * u, y + 20 * u);
                p.lineTo(x + 16.5 * u, y + 20 * u);
                p.lineTo(x + 17.5 * u, y + 7 * u);
                g.draw(p);
            }
            case LIST -> {
                for (int i = 0; i < 3; i++) {
                    double ly = y + (6 + i * 6) * u;
                    g.fill(new Ellipse2D.Double(x + 3.5 * u, ly - 1.25 * u, 2.5 * u, 2.5 * u));
                    g.draw(new Line2D.Double(x + 9 * u, ly, x + 20 * u, ly));
                }
            }
            case INVITE -> {
                g.draw(new Ellipse2D.Double(x + 5 * u, y + 4 * u, 8 * u, 8 * u));
                Path2D p = new Path2D.Double();
                p.moveTo(x + 2.5 * u, y + 20 * u);
                p.quadTo(x + 9 * u, y + 11 * u, x + 15.5 * u, y + 20 * u);
                g.draw(p);
                g.draw(new Line2D.Double(x + 19 * u, y + 8 * u, x + 19 * u, y + 14 * u));
                g.draw(new Line2D.Double(x + 16 * u, y + 11 * u, x + 22 * u, y + 11 * u));
            }
            case FIT -> {
                g.draw(new RoundRectangle2D.Double(x + 3 * u, y + 5 * u, 18 * u, 14 * u, 3 * u, 3 * u));
                g.fill(new RoundRectangle2D.Double(x + 7 * u, y + 9 * u, 10 * u, 6 * u, 1.5 * u, 1.5 * u));
            }
        }
    }

    private static void corner(Graphics2D g, double x1, double y1, double x2, double y2, double x3, double y3) {
        Path2D p = new Path2D.Double();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        p.lineTo(x3, y3);
        g.draw(p);
    }
}
