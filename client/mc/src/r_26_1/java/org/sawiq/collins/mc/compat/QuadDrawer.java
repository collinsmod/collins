package org.sawiq.collins.mc.compat;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import org.sawiq.collins.mc.render.Quad;

/**
 * Draws screen quads with vanilla's unlit, full-bright text render type (26.1+ submit API: geometry is handed to
 * the frame's submit collector and drawn with the other features). Coordinates are relative to the camera.
 */
public final class QuadDrawer {

    private static final Identifier WHITE = Identifier.fromNamespaceAndPath("collins", "screen/white");
    private static boolean whiteRegistered;

    private QuadDrawer() {
    }

    /** Video picture; {@code brightness} 0–2 is applied through the vertex colour (capped at full white). */
    public static void drawTextured(WorldCanvas canvas, ScreenTexture texture, Quad quad, float brightness) {
        int shade = Math.round(Math.min(1f, brightness) * 255);
        canvas.collector().submitCustomGeometry(canvas.poses(), RenderTypes.text(texture.id()),
                (pose, consumer) -> emit(pose, consumer, quad, shade, shade, shade, 255));
    }

    /** Flat colour, used for letterbox bars and screens without a picture. */
    public static void drawSolid(WorldCanvas canvas, Quad quad, int argb) {
        ensureWhite();
        canvas.collector().submitCustomGeometry(canvas.poses(), RenderTypes.text(WHITE),
                (pose, consumer) -> emit(pose, consumer, quad, (argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF,
                        (argb >>> 24) & 0xFF));
    }

    private static void emit(PoseStack.Pose pose, VertexConsumer consumer, Quad quad, int r, int g, int b, int a) {
        float[] p = quad.positions();
        float[] uv = quad.uvs();
        for (int i = 0; i < 4; i++) {
            consumer.addVertex(pose, p[i * 3], p[i * 3 + 1], p[i * 3 + 2])
                    .setColor(r, g, b, a)
                    .setUv(uv[i * 2], uv[i * 2 + 1])
                    .setLight(LightCoordsUtil.FULL_BRIGHT);
        }
    }

    private static void ensureWhite() {
        if (whiteRegistered) {
            return;
        }
        DynamicTexture white = new DynamicTexture(() -> "collins white", 1, 1, false);
        NativeImage pixels = white.getPixels();
        pixels.setPixel(0, 0, 0xFFFFFFFF);
        white.upload();
        Minecraft.getInstance().getTextureManager().register(WHITE, white);
        whiteRegistered = true;
    }
}
