package org.sawiq.collins.fabric;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.compat.WorldCanvas;

/**
 * World render hook for Fabric on 1.21.9, whose Fabric API has no world render event (it came back in 1.21.10).
 * {@code GameRendererMixin} calls {@link #afterLevel()} right after the level pass, while its depth still holds.
 */
public final class FabricWorldRender {

    private static volatile CollinsClient client;

    private FabricWorldRender() {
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
        PoseStack poses = new PoseStack();
        poses.mulPose(camera.rotation().conjugate(new Quaternionf()));
        Vec3 position = camera.position();
        MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        current.renderWorld(new WorldCanvas(poses, buffers), position.x, position.y, position.z);
        buffers.endBatch();
    }
}
