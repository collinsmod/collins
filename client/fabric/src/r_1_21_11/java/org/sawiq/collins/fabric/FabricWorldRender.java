package org.sawiq.collins.fabric;

import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.world.phys.Vec3;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.compat.WorldCanvas;

/** World render hook for Fabric API on 1.21.11 (render-state based world rendering). */
final class FabricWorldRender {

    private FabricWorldRender() {
    }

    static void register(CollinsClient client) {
        WorldRenderEvents.AFTER_ENTITIES.register(context -> {
            Vec3 camera = context.worldState().cameraRenderState.pos;
            client.renderWorld(new WorldCanvas(context.matrices(), context.consumers()), camera.x, camera.y, camera.z);
        });
    }
}
