package org.sawiq.collins.fabric.client.video.screen;

import org.sawiq.collins.fabric.client.video.render.YuvShaderProgram;

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryStack;
import org.sawiq.collins.fabric.client.config.CollinsClientConfig;
import org.sawiq.collins.fabric.client.state.ScreenState;

import java.nio.FloatBuffer;

public final class VideoScreenRenderer {

    private static final double EPS = 0.01; // насколько "над блоком" рисуем

    // Singleton shader program for YUV-to-RGB GPU conversion
    private static YuvShaderProgram yuvShader;

    private VideoScreenRenderer() {}

    public static void init() {
        WorldRenderEvents.LAST.register(VideoScreenRenderer::onLast);
    }

    private static void onLast(WorldRenderContext ctx) {
        MatrixStack matrices = ctx.matrixStack();
        Camera camera = ctx.camera();
        if (matrices == null || camera == null) return;

        MinecraftClient client = MinecraftClient.getInstance();
        VertexConsumerProvider.Immediate consumers = client.getBufferBuilders().getEntityVertexConsumers();

        Vec3d cam = camera.getPos();

        matrices.push();
        matrices.translate(-cam.x, -cam.y, -cam.z);

        MatrixStack.Entry entry = matrices.peek();

        if (!CollinsClientConfig.get().renderVideo) {
            matrices.pop();
            consumers.draw();
            return;
        }

        boolean usedYuvShader = false;

        for (VideoScreen screen : VideoScreenManager.all()) {
            ScreenState st = screen.state();
            if (!VideoScreenManager.isCompatibleWithCurrentWorld(st, client)) continue;
            screen.renderPlayback();

            if (screen.isYuvMode() && screen.hasYuvTextures()) {
                drawScreenYuv(entry, cam, st, screen);
                usedYuvShader = true;
            } else if (screen.hasTexture()) {
                drawScreen(entry, consumers, cam, st, screen.textureId());
            }
        }

        matrices.pop();
        consumers.draw();

        // If we used the YUV shader, restore vanilla GL state
        if (usedYuvShader && yuvShader != null) {
            yuvShader.stop();
            GL11.glDisable(GL11.GL_BLEND);
        }
    }

    // ==================== RGBA path (original) ====================

    private static void drawScreen(MatrixStack.Entry entry,
                                   VertexConsumerProvider consumers,
                                   Vec3d cam,
                                   ScreenState s,
                                   Identifier textureId) {

        RenderLayer layer = RenderLayer.getEntityCutoutNoCullZOffset(textureId);
        VertexConsumer vc = consumers.getBuffer(layer);

        int minX = s.minX(), maxX = s.maxX();
        int minY = s.minY(), maxY = s.maxY();
        int minZ = s.minZ(), maxZ = s.maxZ();

        int overlay = OverlayTexture.DEFAULT_UV;
        int light = LightmapTextureManager.MAX_LIGHT_COORDINATE;

        if (s.axis() == 0) { // XY, Z фиксирован
            double zPlane = minZ + 0.5;
            boolean frontIsNegative = cam.z < zPlane;
            double z = frontIsNegative ? (minZ - EPS) : ((maxZ + 1.0) + EPS);

            double x1 = minX,     y1 = minY;
            double x2 = maxX + 1, y2 = minY;
            double x3 = maxX + 1, y3 = maxY + 1;
            double x4 = minX,     y4 = maxY + 1;

            float nx = 0, ny = 0, nz = (float) (frontIsNegative ? -1.0 : +1.0);

            quadTwoSidedNoMirrorU(vc, entry, frontIsNegative,
                    x2, y1, z,  x1, y2, z,  x4, y3, z,  x3, y4, z,
                    overlay, light, nx, ny, nz);

        } else if (s.axis() == 1) { // XZ, Y фиксирован
            double yPlane = minY + 0.5;
            boolean frontIsNegative = cam.y < yPlane;
            double y = frontIsNegative ? (minY - EPS) : ((maxY + 1.0) + EPS);

            double x1 = minX,     z1 = minZ;
            double x2 = maxX + 1, z2 = minZ;
            double x3 = maxX + 1, z3 = maxZ + 1;
            double x4 = minX,     z4 = maxZ + 1;

            float nx = 0, ny = (float) (frontIsNegative ? -1.0 : +1.0), nz = 0;

            quadTwoSidedNoMirrorU(vc, entry, frontIsNegative,
                    x1, y, z1,  x2, y, z2,  x3, y, z3,  x4, y, z4,
                    overlay, light, nx, ny, nz);

        } else { // axis == 2, YZ, X фиксирован
            double xPlane = minX + 0.5;
            boolean frontIsNegative = cam.x < xPlane;
            double x = frontIsNegative ? (minX - EPS) : ((maxX + 1.0) + EPS);

            double y1 = minY,     z1 = minZ;
            double y2 = minY,     z2 = maxZ + 1;
            double y3 = maxY + 1, z3 = maxZ + 1;
            double y4 = maxY + 1, z4 = minZ;

            float nx = (float) (frontIsNegative ? -1.0 : +1.0), ny = 0, nz = 0;

            quadTwoSidedNoMirrorU(vc, entry, frontIsNegative,
                    x, y1, z1,  x, y2, z2,  x, y3, z3,  x, y4, z4,
                    overlay, light, nx, ny, nz);
        }
    }

    private static void quadTwoSidedNoMirrorU(VertexConsumer vc, MatrixStack.Entry e,
                                              boolean flipUFront,
                                              double x1, double y1, double z1,
                                              double x2, double y2, double z2,
                                              double x3, double y3, double z3,
                                              double x4, double y4, double z4,
                                              int overlay, int light,
                                              float nx, float ny, float nz) {

        if (!flipUFront) {
            v(vc, e, x1, y1, z1, 0, 1, overlay, light, nx, ny, nz);
            v(vc, e, x2, y2, z2, 1, 1, overlay, light, nx, ny, nz);
            v(vc, e, x3, y3, z3, 1, 0, overlay, light, nx, ny, nz);
            v(vc, e, x4, y4, z4, 0, 0, overlay, light, nx, ny, nz);

            v(vc, e, x1, y1, z1, 1, 1, overlay, light, -nx, -ny, -nz);
            v(vc, e, x2, y2, z2, 0, 1, overlay, light, -nx, -ny, -nz);
            v(vc, e, x3, y3, z3, 0, 0, overlay, light, -nx, -ny, -nz);
            v(vc, e, x4, y4, z4, 1, 0, overlay, light, -nx, -ny, -nz);
            return;
        }

        v(vc, e, x1, y1, z1, 1, 1, overlay, light, nx, ny, nz);
        v(vc, e, x2, y2, z2, 0, 1, overlay, light, nx, ny, nz);
        v(vc, e, x3, y3, z3, 0, 0, overlay, light, nx, ny, nz);
        v(vc, e, x4, y4, z4, 1, 0, overlay, light, nx, ny, nz);

        v(vc, e, x1, y1, z1, 0, 1, overlay, light, -nx, -ny, -nz);
        v(vc, e, x2, y2, z2, 1, 1, overlay, light, -nx, -ny, -nz);
        v(vc, e, x3, y3, z3, 1, 0, overlay, light, -nx, -ny, -nz);
        v(vc, e, x4, y4, z4, 0, 0, overlay, light, -nx, -ny, -nz);
    }

    private static void v(VertexConsumer vc,
                          MatrixStack.Entry entry,
                          double x, double y, double z,
                          float u, float v,
                          int overlay, int light,
                          float nx, float ny, float nz) {

        Vector3f p = new Vector3f((float) x, (float) y, (float) z);
        entry.getPositionMatrix().transformPosition(p);

        Vector3f n = new Vector3f(nx, ny, nz);
        entry.getNormalMatrix().transform(n);
        n.normalize();

        int color = 0xFFFFFFFF;
        vc.vertex(p.x, p.y, p.z, color, u, v, overlay, light, n.x, n.y, n.z);
    }

    // ==================== YUV GPU path ====================

    /**
     * Draws a video screen using the custom YUV-to-RGB shader.
     * Bypasses the vanilla RenderLayer system and renders directly via OpenGL.
     */
    private static void drawScreenYuv(MatrixStack.Entry entry,
                                      Vec3d cam,
                                      ScreenState s,
                                      VideoScreen screen) {
        if (yuvShader == null) {
            yuvShader = new YuvShaderProgram();
        }
        if (!yuvShader.use()) {
            // Shader failed to compile — fall back to RGBA path if possible
            return;
        }

        // Enable blending for transparency
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glDisable(GL11.GL_CULL_FACE); // two-sided rendering

        // Set matrices: model-view from MatrixStack, projection from current GL state
        Matrix4f modelView = entry.getPositionMatrix();

        float[] mvArray = new float[16];
        modelView.get(mvArray);

        // Grab the projection matrix that Minecraft has already set up
        float[] projArray = new float[16];
        GL11.glGetFloatv(GL11.GL_PROJECTION_MATRIX, projArray);

        yuvShader.setModelViewMatrix(mvArray);
        yuvShader.setProjectionMatrix(projArray);

        // Bind the three YUV plane textures
        yuvShader.bindYuvTextures(screen.yTexId(), screen.uTexId(), screen.vTexId());

        // Build quad vertices for this screen
        int minX = s.minX(), maxX = s.maxX();
        int minY = s.minY(), maxY = s.maxY();
        int minZ = s.minZ(), maxZ = s.maxZ();

        if (s.axis() == 0) { // XY plane, Z fixed
            double zPlane = minZ + 0.5;
            boolean frontIsNegative = cam.z < zPlane;
            double z = frontIsNegative ? (minZ - EPS) : ((maxZ + 1.0) + EPS);

            if (frontIsNegative) {
                drawYuvQuad(entry, maxX + 1, minY, z, minX, minY, z, minX, maxY + 1, z, maxX + 1, maxY + 1, z);
            } else {
                drawYuvQuad(entry, minX, minY, z, maxX + 1, minY, z, maxX + 1, maxY + 1, z, minX, maxY + 1, z);
            }
        } else if (s.axis() == 1) { // XZ plane, Y fixed
            double yPlane = minY + 0.5;
            boolean frontIsNegative = cam.y < yPlane;
            double y = frontIsNegative ? (minY - EPS) : ((maxY + 1.0) + EPS);

            if (frontIsNegative) {
                drawYuvQuad(entry, maxX + 1, y, minZ, minX, y, minZ, minX, y, maxZ + 1, maxX + 1, y, maxZ + 1);
            } else {
                drawYuvQuad(entry, minX, y, minZ, maxX + 1, y, minZ, maxX + 1, y, maxZ + 1, minX, y, maxZ + 1);
            }
        } else { // YZ plane, X fixed
            double xPlane = minX + 0.5;
            boolean frontIsNegative = cam.x < xPlane;
            double x = frontIsNegative ? (minX - EPS) : ((maxX + 1.0) + EPS);

            if (frontIsNegative) {
                drawYuvQuad(entry, x, minY, maxZ + 1, x, minY, minZ, x, maxY + 1, minZ, x, maxY + 1, maxZ + 1);
            } else {
                drawYuvQuad(entry, x, minY, minZ, x, minY, maxZ + 1, x, maxY + 1, maxZ + 1, x, maxY + 1, minZ);
            }
        }
    }

    /**
     * Draws a single quad as a triangle strip with the YUV shader.
     * Vertex order: bottom-left, bottom-right, top-left, top-right (UV: 0,0 → 1,0 → 0,1 → 1,1).
     */
    private static void drawYuvQuad(MatrixStack.Entry entry,
                                    double x1, double y1, double z1,
                                    double x2, double y2, double z2,
                                    double x3, double y3, double z3,
                                    double x4, double y4, double z4) {
        // Transform vertices by the model-view matrix
        Vector3f p1 = new Vector3f((float) x1, (float) y1, (float) z1);
        Vector3f p2 = new Vector3f((float) x2, (float) y2, (float) z2);
        Vector3f p3 = new Vector3f((float) x3, (float) y3, (float) z3);
        Vector3f p4 = new Vector3f((float) x4, (float) y4, (float) z4);

        entry.getPositionMatrix().transformPosition(p1);
        entry.getPositionMatrix().transformPosition(p2);
        entry.getPositionMatrix().transformPosition(p3);
        entry.getPositionMatrix().transformPosition(p4);

        // Build interleaved vertex data: 4 vertices × 9 floats (pos.xyz, uv.xy, color.rgba)
        // Triangle strip order: v1 (bottom-left, uv 0,0), v2 (bottom-right, uv 1,0),
        //                       v3 (top-left, uv 0,1), v4 (top-right, uv 1,1)
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer vertices = stack.mallocFloat(4 * 9);

            // v1: bottom-left
            vertices.put(p1.x).put(p1.y).put(p1.z);
            vertices.put(0f).put(1f);  // uv: (0, 1) — flip V because texture origin is top-left
            vertices.put(1f).put(1f).put(1f).put(1f); // white, opaque

            // v2: bottom-right
            vertices.put(p2.x).put(p2.y).put(p2.z);
            vertices.put(1f).put(1f);
            vertices.put(1f).put(1f).put(1f).put(1f);

            // v3: top-left
            vertices.put(p3.x).put(p3.y).put(p3.z);
            vertices.put(0f).put(0f);
            vertices.put(1f).put(1f).put(1f).put(1f);

            // v4: top-right
            vertices.put(p4.x).put(p4.y).put(p4.z);
            vertices.put(1f).put(0f);
            vertices.put(1f).put(1f).put(1f).put(1f);

            vertices.flip();
            yuvShader.drawQuad(vertices);
        }
    }
}
