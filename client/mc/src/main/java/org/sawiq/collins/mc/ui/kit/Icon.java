package org.sawiq.collins.mc.ui.kit;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.util.EnumMap;
import java.util.Map;

/**
 * Icons drawn on a 24 x 24 grid with 2-unit round strokes, the usual line-icon proportions. Each icon is turned
 * into one filled outline once and then only scaled, so lines keep the same weight everywhere and need no font
 * or image.
 */
public enum Icon {
    PLAY, PAUSE, STOP, BACK, FORWARD, VOLUME, MUTED, FULLSCREEN, SETTINGS, CLOSE, LINK, LOOP, TRASH, LIST, INVITE, FIT,
    FOLDER, FILM, UP;

    private static final BasicStroke LINE = new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
    /** Rounds the corners of filled shapes such as the play triangle. */
    private static final BasicStroke SOFTEN = new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
    private static final Map<Icon, Area> OUTLINES = new EnumMap<>(Icon.class);

    /** Paints the icon in a {@code size} square at {@code x, y}; the box is snapped to whole pixels. */
    public void paint(Ui ui, double x, double y, double size, Color color) {
        double box = Math.round(size);
        AffineTransform place = AffineTransform.getTranslateInstance(Math.round(x), Math.round(y));
        place.scale(box / 24, box / 24);
        ui.fill(place.createTransformedShape(outline()), color);
    }

    private synchronized Area outline() {
        return OUTLINES.computeIfAbsent(this, Icon::build);
    }

    private Area build() {
        Area area = new Area();
        switch (this) {
            case PLAY -> solid(area, polygon(8, 5.5, 19, 12, 8, 18.5));
            case PAUSE -> {
                area.add(new Area(new RoundRectangle2D.Double(6, 5, 4.5, 14, 2, 2)));
                area.add(new Area(new RoundRectangle2D.Double(13.5, 5, 4.5, 14, 2, 2)));
            }
            case STOP -> area.add(new Area(new RoundRectangle2D.Double(6, 6, 12, 12, 3.5, 3.5)));
            case BACK -> {
                solid(area, polygon(11.5, 6.5, 4, 12, 11.5, 17.5));
                solid(area, polygon(20, 6.5, 12.5, 12, 20, 17.5));
            }
            case FORWARD -> {
                solid(area, polygon(12.5, 6.5, 20, 12, 12.5, 17.5));
                solid(area, polygon(4, 6.5, 11.5, 12, 4, 17.5));
            }
            case VOLUME, MUTED -> {
                solid(area, polygon(4, 9.5, 7.5, 9.5, 12, 5.5, 12, 18.5, 7.5, 14.5, 4, 14.5));
                if (this == VOLUME) {
                    line(area, new Arc2D.Double(8.5, 8.5, 7, 7, -50, 100, Arc2D.OPEN));
                    line(area, new Arc2D.Double(6, 5, 14, 14, -55, 110, Arc2D.OPEN));
                } else {
                    line(area, new Line2D.Double(16, 9.5, 21, 14.5));
                    line(area, new Line2D.Double(21, 9.5, 16, 14.5));
                }
            }
            case FULLSCREEN -> {
                line(area, polyline(4, 9, 4, 4, 9, 4));
                line(area, polyline(15, 4, 20, 4, 20, 9));
                line(area, polyline(20, 15, 20, 20, 15, 20));
                line(area, polyline(9, 20, 4, 20, 4, 15));
            }
            case SETTINGS -> gear(area);
            case CLOSE -> {
                line(area, new Line2D.Double(6.5, 6.5, 17.5, 17.5));
                line(area, new Line2D.Double(17.5, 6.5, 6.5, 17.5));
            }
            case LINK -> {
                AffineTransform tilt = AffineTransform.getRotateInstance(Math.toRadians(-45), 12, 12);
                line(area, tilt.createTransformedShape(new RoundRectangle2D.Double(2.5, 8.5, 11, 7, 7, 7)));
                line(area, tilt.createTransformedShape(new RoundRectangle2D.Double(10.5, 8.5, 11, 7, 7, 7)));
            }
            case LOOP -> {
                Path2D top = new Path2D.Double();
                top.moveTo(4, 12);
                top.lineTo(4, 10);
                top.quadTo(4, 6.5, 7.5, 6.5);
                top.lineTo(19, 6.5);
                line(area, top);
                line(area, polyline(16, 3.5, 19, 6.5, 16, 9.5));
                Path2D bottom = new Path2D.Double();
                bottom.moveTo(20, 12);
                bottom.lineTo(20, 14);
                bottom.quadTo(20, 17.5, 16.5, 17.5);
                bottom.lineTo(5, 17.5);
                line(area, bottom);
                line(area, polyline(8, 14.5, 5, 17.5, 8, 20.5));
            }
            case TRASH -> {
                line(area, new Line2D.Double(3.5, 6.5, 20.5, 6.5));
                line(area, polyline(9, 6.5, 9, 4, 15, 4, 15, 6.5));
                Path2D body = new Path2D.Double();
                body.moveTo(5.5, 6.5);
                body.lineTo(6.5, 18.5);
                body.quadTo(6.7, 20.5, 8.5, 20.5);
                body.lineTo(15.5, 20.5);
                body.quadTo(17.3, 20.5, 17.5, 18.5);
                body.lineTo(18.5, 6.5);
                line(area, body);
                line(area, new Line2D.Double(10, 10.5, 10, 16.5));
                line(area, new Line2D.Double(14, 10.5, 14, 16.5));
            }
            case LIST -> {
                for (double row : new double[] {6, 12, 18}) {
                    area.add(new Area(new Ellipse2D.Double(2.75, row - 1.5, 3, 3)));
                    line(area, new Line2D.Double(9, row, 21, row));
                }
            }
            case INVITE -> {
                line(area, new Ellipse2D.Double(5.5, 4, 7, 7));
                Path2D shoulders = new Path2D.Double();
                shoulders.moveTo(3, 20);
                shoulders.curveTo(3, 15.5, 6, 14, 9, 14);
                shoulders.curveTo(12, 14, 15, 15.5, 15, 20);
                line(area, shoulders);
                line(area, new Line2D.Double(19, 8, 19, 14));
                line(area, new Line2D.Double(16, 11, 22, 11));
            }
            case FIT -> {
                line(area, new RoundRectangle2D.Double(3, 5, 18, 14, 5, 5));
                line(area, polyline(7.5, 11.5, 7.5, 9, 10, 9));
                line(area, polyline(16.5, 12.5, 16.5, 15, 14, 15));
            }
            case FOLDER -> {
                Path2D folder = new Path2D.Double();
                folder.moveTo(3, 17.5);
                folder.lineTo(3, 6.5);
                folder.quadTo(3, 4.5, 5, 4.5);
                folder.lineTo(9.5, 4.5);
                folder.lineTo(11.5, 7);
                folder.lineTo(19, 7);
                folder.quadTo(21, 7, 21, 9);
                folder.lineTo(21, 17.5);
                folder.quadTo(21, 19.5, 19, 19.5);
                folder.lineTo(5, 19.5);
                folder.quadTo(3, 19.5, 3, 17.5);
                folder.closePath();
                line(area, folder);
            }
            case FILM -> {
                line(area, new RoundRectangle2D.Double(4, 3, 16, 18, 4, 4));
                solid(area, polygon(10, 8.5, 15.5, 12, 10, 15.5));
            }
            case UP -> {
                line(area, new Line2D.Double(12, 19, 12, 5.5));
                line(area, polyline(6.5, 11, 12, 5.5, 17.5, 11));
            }
        }
        return area;
    }

    /** A cog: a solid ring with eight square teeth and a round hole. */
    private static void gear(Area area) {
        Area cog = new Area(new Ellipse2D.Double(4.5, 4.5, 15, 15));
        for (int i = 0; i < 8; i++) {
            Shape tooth = new RoundRectangle2D.Double(10, 1.5, 4, 5, 1.6, 1.6);
            cog.add(new Area(AffineTransform.getRotateInstance(Math.PI / 4 * i, 12, 12).createTransformedShape(tooth)));
        }
        cog.subtract(new Area(new Ellipse2D.Double(8.5, 8.5, 7, 7)));
        area.add(cog);
    }

    private static void line(Area area, Shape shape) {
        area.add(new Area(LINE.createStrokedShape(shape)));
    }

    /** A filled shape with its corners softened, so triangles do not end in needle points. */
    private static void solid(Area area, Shape shape) {
        area.add(new Area(shape));
        area.add(new Area(SOFTEN.createStrokedShape(shape)));
    }

    private static Path2D polygon(double... points) {
        Path2D path = polyline(points);
        path.closePath();
        return path;
    }

    private static Path2D polyline(double... points) {
        Path2D path = new Path2D.Double();
        path.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) {
            path.lineTo(points[i], points[i + 1]);
        }
        return path;
    }
}
