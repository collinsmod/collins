package org.sawiq.collins.forge;

import com.mojang.blaze3d.framegraph.FramePass;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.client.renderer.state.LevelRenderState;
import net.minecraftforge.client.FramePassManager;
import net.minecraftforge.client.event.AddFramePassEvent;
import org.joml.Quaternionf;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.compat.CollinsPayload;
import org.sawiq.collins.mc.compat.WorldCanvas;

/**
 * World render hook for Forge on 1.21.10 - 1.21.11. Forge has no render-stage event on these versions, so screens
 * draw in their own frame-graph pass on the main target, after vanilla has set up the camera.
 */
final class ForgeWorldRender {

    private ForgeWorldRender() {
    }

    static void register(CollinsClient client) {
        // Derived from the channel id so the pass id never names its type, which 1.21.11 renamed to Identifier.
        AddFramePassEvent.BUS.addListener(event ->
                event.addPass(CollinsPayload.TYPE.id().withPath("screens"), new ScreensPass(client)));
    }

    private record ScreensPass(CollinsClient client) implements FramePassManager.PassDefinition {
        @Override
        public void extracts(LevelTargetBundle bundle, FramePass pass, DeltaTracker deltaTracker) {
            bundle.main = pass.readsAndWrites(bundle.main);
        }

        @Override
        public void executes(LevelRenderState state) {
            CameraRenderState camera = state.cameraRenderState;
            if (camera == null || !camera.initialized) {
                return;
            }
            // The pass runs outside vanilla's view transform, so apply the camera rotation ourselves.
            PoseStack poses = new PoseStack();
            poses.mulPose(new Quaternionf(camera.orientation).conjugate());
            MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
            client.renderWorld(new WorldCanvas(poses, buffers), camera.pos.x, camera.pos.y, camera.pos.z);
            buffers.endBatch();
        }
    }
}
