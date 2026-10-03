package org.sawiq.collins.domain.screen;

import java.util.Objects;

/**
 * Per-screen presentation settings controlled by the server.
 *
 * @param volume          0.0 – 2.0, multiplied with each player's own volume
 * @param hearRadius      blocks from the screen surface at which the sound fades out completely
 * @param brightness      0.0 – 2.0 applied in the shader
 * @param maxVideoHeight  quality cap in pixels (for example 720), or {@code 0} for automatic
 */
public record ScreenSettings(float volume, int hearRadius, float brightness, FitMode fit, int maxVideoHeight) {

    public static final float MAX_VOLUME = 2.0f;
    public static final int MIN_HEAR_RADIUS = 1;
    public static final int MAX_HEAR_RADIUS = 256;
    public static final float MAX_BRIGHTNESS = 2.0f;
    public static final int MAX_VIDEO_HEIGHT = 4320;

    public static final ScreenSettings DEFAULTS = new ScreenSettings(1.0f, 48, 1.0f, FitMode.FIT, 0);

    public ScreenSettings {
        Objects.requireNonNull(fit, "fit");
        volume = clamp(volume, 0f, MAX_VOLUME);
        brightness = clamp(brightness, 0f, MAX_BRIGHTNESS);
        hearRadius = Math.clamp(hearRadius, MIN_HEAR_RADIUS, MAX_HEAR_RADIUS);
        maxVideoHeight = Math.clamp(maxVideoHeight, 0, MAX_VIDEO_HEIGHT);
    }

    private static float clamp(float value, float min, float max) {
        if (Float.isNaN(value)) {
            return min;
        }
        return Math.clamp(value, min, max);
    }

    public ScreenSettings withVolume(float newVolume) {
        return new ScreenSettings(newVolume, hearRadius, brightness, fit, maxVideoHeight);
    }

    public ScreenSettings withHearRadius(int newRadius) {
        return new ScreenSettings(volume, newRadius, brightness, fit, maxVideoHeight);
    }

    public ScreenSettings withBrightness(float newBrightness) {
        return new ScreenSettings(volume, hearRadius, newBrightness, fit, maxVideoHeight);
    }

    public ScreenSettings withFit(FitMode newFit) {
        return new ScreenSettings(volume, hearRadius, brightness, newFit, maxVideoHeight);
    }

    public ScreenSettings withMaxVideoHeight(int newHeight) {
        return new ScreenSettings(volume, hearRadius, brightness, fit, newHeight);
    }
}
