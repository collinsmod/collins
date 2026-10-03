package org.sawiq.collins.mc.render;

/**
 * Four corners (bottom-left, bottom-right, top-right, top-left as seen by the viewer) with texture coordinates.
 * Positions are relative to the camera when drawn.
 */
public record Quad(float[] positions, float[] uvs) {

    public Quad {
        if (positions.length != 12 || uvs.length != 8) {
            throw new IllegalArgumentException("A quad has 4 corners");
        }
    }
}
