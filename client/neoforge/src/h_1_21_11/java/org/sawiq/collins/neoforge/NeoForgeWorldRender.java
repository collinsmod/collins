package org.sawiq.collins.neoforge;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.compat.WorldCanvas;

/** World render hook for NeoForge on 1.21.11 (render-state based world rendering). */
final class NeoForgeWorldRender {

    private NeoForgeWorldRender() {
    }

    static void register(IEventBus bus, CollinsClient client) {
        bus.addListener((RenderLevelStageEvent.AfterEntities event) -> {
            PoseStack poses = event.getPoseStack() != null ? event.getPoseStack() : new PoseStack();
            Vec3 camera = event.getLevelRenderState().cameraRenderState.pos;
            MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
            client.renderWorld(new WorldCanvas(poses, buffers), camera.x, camera.y, camera.z);
            buffers.endBatch();
        });
    }
}
