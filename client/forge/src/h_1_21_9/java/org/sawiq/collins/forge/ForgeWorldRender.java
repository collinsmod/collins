package org.sawiq.collins.forge;

import com.mojang.blaze3d.framegraph.FramePass;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.FramePassManager;
import net.minecraftforge.client.event.AddFramePassEvent;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.compat.WorldCanvas;

/**
 * World render hook for Forge on 1.21.9, whose pass definition is just {@code targets} plus {@code executes}.
 * Screens draw in their own frame-graph pass on the main target.
 */
final class ForgeWorldRender {

    private static final ResourceLocation PASS = ResourceLocation.fromNamespaceAndPath("collins", "screens");

    private ForgeWorldRender() {
    }

    static void register(CollinsClient client) {
        AddFramePassEvent.BUS.addListener(event -> event.addPass(PASS, new ScreensPass(client)));
    }

    private record ScreensPass(CollinsClient client) implements FramePassManager.PassDefinition {
        @Override
        public void targets(LevelTargetBundle bundle, FramePass pass) {
            bundle.main = pass.readsAndWrites(bundle.main);
        }

        @Override
        public void executes() {
            Camera camera = Minecraft.getInstance().gameRenderer.getMainCamera();
            if (!camera.isInitialized()) {
                return;
            }
            Vec3 position = camera.position();
            MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
            client.renderWorld(new WorldCanvas(new PoseStack(), buffers), position.x, position.y, position.z);
            buffers.endBatch();
        }
    }
}
