package org.sawiq.collins.forge;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.compat.WorldCanvas;

/**
 * World render hook for Forge on 1.21.1 - 1.21.7, called from {@code GameRendererMixin}. These Forge versions have
 * no level render event, so screens draw right after vanilla's level pass, while its depth and projection still hold.
 */
public final class ForgeWorldRender {

    private static volatile CollinsClient client;

    private ForgeWorldRender() {
    }

    static void register(CollinsClient collinsClient) {
        client = collinsClient;
    }

    /** Render thread, once per frame after the level is drawn and before the hand. */
    public static void afterLevel() {
        CollinsClient current = client;
        Camera camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        if (current == null || !camera.isInitialized()) {
            return;
        }
        // Vanilla has already popped its view transform here, so apply the camera rotation the same way it does.
        PoseStack poses = new PoseStack();
        poses.mulPose(camera.rotation().conjugate(new Quaternionf()));
        Vec3 position = camera.getPosition();
        MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        current.renderWorld(new WorldCanvas(poses, buffers), position.x, position.y, position.z);
        buffers.endBatch();
    }
}
