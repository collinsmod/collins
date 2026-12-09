package org.sawiq.collins.mc.render;

import org.sawiq.collins.domain.screen.BlockPos;
import org.sawiq.collins.domain.screen.FitMode;
import org.sawiq.collins.domain.screen.ScreenBounds;

/**
 * Where a screen's picture lies in the world.
 *
 * <p>The picture sits on the outer face of the screen's block layer, a hair in front of it to avoid z-fighting.
 * Corners are ordered so that the viewer sees the picture upright and counter-clockwise (front-facing).
 */
public final class ScreenGeometry {

    private static final double FACE_OFFSET = 0.004;
    /** How far overlays (loading dots, error mark) float in front of the picture. */
    private static final double OVERLAY_LIFT = 0.003;

    /** World-space corner positions: bottom-left, bottom-right, top-right, top-left; 4 × xyz. */
    private final double[] corners;
    private final double widthBlocks;
    private final double heightBlocks;

    private ScreenGeometry(double[] corners, double widthBlocks, double heightBlocks) {
        this.corners = corners;
        this.widthBlocks = widthBlocks;
        this.heightBlocks = heightBlocks;
    }

    public static ScreenGeometry of(ScreenBounds bounds) {
        BlockPos min = bounds.min();
        BlockPos max = bounds.max();
        double x0 = min.x();
        double x1 = max.x() + 1;
        double y0 = min.y();
        double y1 = max.y() + 1;
        double z0 = min.z();
        double z1 = max.z() + 1;
        double[] c = switch (bounds.facing()) {
            case SOUTH -> new double[] {x0, y0, z1 + FACE_OFFSET, x1, y0, z1 + FACE_OFFSET, x1, y1, z1 + FACE_OFFSET, x0, y1, z1 + FACE_OFFSET};
            case NORTH -> new double[] {x1, y0, z0 - FACE_OFFSET, x0, y0, z0 - FACE_OFFSET, x0, y1, z0 - FACE_OFFSET, x1, y1, z0 - FACE_OFFSET};
            case EAST -> new double[] {x1 + FACE_OFFSET, y0, z1, x1 + FACE_OFFSET, y0, z0, x1 + FACE_OFFSET, y1, z0, x1 + FACE_OFFSET, y1, z1};
            case WEST -> new double[] {x0 - FACE_OFFSET, y0, z0, x0 - FACE_OFFSET, y0, z1, x0 - FACE_OFFSET, y1, z1, x0 - FACE_OFFSET, y1, z0};
            case UP -> new double[] {x0, y1 + FACE_OFFSET, z1, x1, y1 + FACE_OFFSET, z1, x1, y1 + FACE_OFFSET, z0, x0, y1 + FACE_OFFSET, z0};
            case DOWN -> new double[] {x0, y0 - FACE_OFFSET, z0, x1, y0 - FACE_OFFSET, z0, x1, y0 - FACE_OFFSET, z1, x0, y0 - FACE_OFFSET, z1};
        };
        return new ScreenGeometry(c, bounds.widthBlocks(), bounds.heightBlocks());
    }

    public double widthBlocks() {
        return widthBlocks;
    }

    public double heightBlocks() {
        return heightBlocks;
    }

    /** Point on the picture at fractions {@code (u, v)} of its width and height from the bottom-left corner. */
    public double[] pointAt(double u, double v) {
        double[] p = new double[3];
        for (int axis = 0; axis < 3; axis++) {
            double bottomLeft = corners[axis];
            double bottomRight = corners[3 + axis];
            double topLeft = corners[9 + axis];
            p[axis] = bottomLeft + (bottomRight - bottomLeft) * u + (topLeft - bottomLeft) * v;
        }
        return p;
    }

    public double[] center() {
        return pointAt(0.5, 0.5);
    }

    /** The whole screen surface relative to the camera, with full texture coordinates. */
    public Quad fullQuad(double cameraX, double cameraY, double cameraZ) {
        return quad(0, 0, 1, 1, 0, 0, 1, 1, cameraX, cameraY, cameraZ);
    }

    /**
     * The picture's quad for a video of {@code videoWidth × videoHeight} under {@code fit}: FIT shrinks the quad
     * (bars are drawn separately), FILL crops the texture, STRETCH ignores the aspect ratio.
     */
    public Quad pictureQuad(FitMode fit, int videoWidth, int videoHeight, double cameraX, double cameraY, double cameraZ) {
        if (fit == FitMode.STRETCH || videoWidth <= 0 || videoHeight <= 0) {
            return fullQuad(cameraX, cameraY, cameraZ);
        }
        double screenAspect = widthBlocks / heightBlocks;
        double videoAspect = (double) videoWidth / videoHeight;
        if (fit == FitMode.FIT) {
            double w = videoAspect > screenAspect ? 1 : videoAspect / screenAspect;
            double h = videoAspect > screenAspect ? screenAspect / videoAspect : 1;
            double u0 = (1 - w) / 2;
            double v0 = (1 - h) / 2;
            return quad(u0, v0, u0 + w, v0 + h, 0, 0, 1, 1, cameraX, cameraY, cameraZ);
        }
        double uSpan = videoAspect > screenAspect ? screenAspect / videoAspect : 1;
        double vSpan = videoAspect > screenAspect ? 1 : videoAspect / screenAspect;
        double tu0 = (1 - uSpan) / 2;
        double tv0 = (1 - vSpan) / 2;
        return quad(0, 0, 1, 1, tu0, tv0, tu0 + uSpan, tv0 + vSpan, cameraX, cameraY, cameraZ);
    }

    /**
     * The uncovered strips around a FIT picture (empty for FILL and STRETCH), so bars never overlap the picture
     * and cannot z-fight with it.
     */
    public java.util.List<Quad> letterboxBars(FitMode fit, int videoWidth, int videoHeight, double cameraX, double cameraY,
                                              double cameraZ) {
        if (fit != FitMode.FIT || videoWidth <= 0 || videoHeight <= 0) {
            return java.util.List.of();
        }
        double screenAspect = widthBlocks / heightBlocks;
        double videoAspect = (double) videoWidth / videoHeight;
        java.util.List<Quad> bars = new java.util.ArrayList<>(2);
        if (videoAspect > screenAspect) {
            double h = screenAspect / videoAspect;
            double v0 = (1 - h) / 2;
            bars.add(quad(0, 0, 1, v0, 0, 0, 1, 1, cameraX, cameraY, cameraZ));
            bars.add(quad(0, v0 + h, 1, 1, 0, 0, 1, 1, cameraX, cameraY, cameraZ));
        } else if (videoAspect < screenAspect) {
            double w = videoAspect / screenAspect;
            double u0 = (1 - w) / 2;
            bars.add(quad(0, 0, u0, 1, 0, 0, 1, 1, cameraX, cameraY, cameraZ));
            bars.add(quad(u0 + w, 0, 1, 1, 0, 0, 1, 1, cameraX, cameraY, cameraZ));
        }
        return bars;
    }

    /**
     * A plain patch of the surface, lifted slightly towards the viewer so it can be drawn over the picture.
     *
     * @param u0..u1 fractions of the width, left to right
     * @param v0..v1 fractions of the height, bottom to top
     */
    public Quad overlay(double u0, double v0, double u1, double v1, double cameraX, double cameraY, double cameraZ) {
        double[] eu = {corners[3] - corners[0], corners[4] - corners[1], corners[5] - corners[2]};
        double[] ev = {corners[9] - corners[0], corners[10] - corners[1], corners[11] - corners[2]};
        double[] normal = cross(eu, ev);
        double length = Math.sqrt(dot(normal, normal));
        double lift = OVERLAY_LIFT / length;
        return quad(u0, v0, u1, v1, 0, 0, 1, 1, cameraX - normal[0] * lift, cameraY - normal[1] * lift,
                cameraZ - normal[2] * lift);
    }

    /**
     * @param s0..s1 fractions of the surface covered (u to the right, v upwards)
     * @param t0..t1 texture window (texture v runs downwards, so it is flipped here)
     */
    private Quad quad(double s0, double sv0, double s1, double sv1, double t0, double tv0, double t1, double tv1,
                      double cameraX, double cameraY, double cameraZ) {
        double[][] corners = {pointAt(s0, sv0), pointAt(s1, sv0), pointAt(s1, sv1), pointAt(s0, sv1)};
        float[] positions = new float[12];
        for (int i = 0; i < 4; i++) {
            positions[i * 3] = (float) (corners[i][0] - cameraX);
            positions[i * 3 + 1] = (float) (corners[i][1] - cameraY);
            positions[i * 3 + 2] = (float) (corners[i][2] - cameraZ);
        }
        float[] uvs = {(float) t0, (float) tv1, (float) t1, (float) tv1, (float) t1, (float) tv0, (float) t0, (float) tv0};
        return new Quad(positions, uvs);
    }

    /**
     * Distance along the ray to where it crosses the picture, or -1 when it misses or hits the back side.
     *
     * @param origin    ray start (eye position)
     * @param direction normalized look vector
     */
    public double raycast(double[] origin, double[] direction) {
        double[] bl = {corners[0], corners[1], corners[2]};
        double[] eu = {corners[3] - bl[0], corners[4] - bl[1], corners[5] - bl[2]};
        double[] ev = {corners[9] - bl[0], corners[10] - bl[1], corners[11] - bl[2]};
        double[] normal = cross(eu, ev);
        double denominator = dot(normal, direction);
        if (denominator >= 0) {
            return -1; // parallel or looking at the back
        }
        double[] toOrigin = {origin[0] - bl[0], origin[1] - bl[1], origin[2] - bl[2]};
        double t = -dot(normal, toOrigin) / denominator;
        if (t < 0) {
            return -1;
        }
        double[] hit = {toOrigin[0] + direction[0] * t, toOrigin[1] + direction[1] * t, toOrigin[2] + direction[2] * t};
        double u = dot(hit, eu) / dot(eu, eu);
        double v = dot(hit, ev) / dot(ev, ev);
        return u >= 0 && u <= 1 && v >= 0 && v <= 1 ? t : -1;
    }

    /** Closest point of the picture to {@code (x, y, z)}, for positional audio on large screens. */
    public double[] closestPoint(double x, double y, double z) {
        double[] bl = {corners[0], corners[1], corners[2]};
        double[] eu = {corners[3] - bl[0], corners[4] - bl[1], corners[5] - bl[2]};
        double[] ev = {corners[9] - bl[0], corners[10] - bl[1], corners[11] - bl[2]};
        double[] rel = {x - bl[0], y - bl[1], z - bl[2]};
        double u = Math.clamp(dot(rel, eu) / dot(eu, eu), 0, 1);
        double v = Math.clamp(dot(rel, ev) / dot(ev, ev), 0, 1);
        return pointAt(u, v);
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    private static double[] cross(double[] a, double[] b) {
        return new double[] {a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }
}
