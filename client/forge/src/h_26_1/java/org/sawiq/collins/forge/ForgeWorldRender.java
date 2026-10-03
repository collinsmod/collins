package org.sawiq.collins.forge;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.world.phys.Vec3;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.compat.WorldCanvas;

/** World render hook for Forge on 26.1+, called from {@code LevelRendererMixin}. */
public final class ForgeWorldRender {

    private static volatile CollinsClient client;

    private ForgeWorldRender() {
    }

    static void register(CollinsClient collinsClient) {
        client = collinsClient;
    }

    /** Render thread, once per frame while vanilla collects its features. */
    public static void submit(LevelRenderState state, SubmitNodeCollector collector) {
        CollinsClient current = client;
        if (current == null || state.cameraRenderState == null) {
            return;
        }
        Vec3 camera = state.cameraRenderState.pos;
        current.renderWorld(new WorldCanvas(new PoseStack(), collector), camera.x, camera.y, camera.z);
    }
}
