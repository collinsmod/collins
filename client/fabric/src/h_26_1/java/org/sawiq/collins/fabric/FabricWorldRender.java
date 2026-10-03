package org.sawiq.collins.fabric;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.world.phys.Vec3;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.compat.WorldCanvas;

/** World render hook for Fabric API on 26.1+: screens are submitted with the frame's other features. */
final class FabricWorldRender {

    private FabricWorldRender() {
    }

    static void register(CollinsClient client) {
        LevelRenderEvents.COLLECT_SUBMITS.register(context -> {
            Vec3 camera = context.levelState().cameraRenderState.pos;
            client.renderWorld(new WorldCanvas(context.poseStack(), context.submitNodeCollector()), camera.x, camera.y, camera.z);
        });
    }
}
