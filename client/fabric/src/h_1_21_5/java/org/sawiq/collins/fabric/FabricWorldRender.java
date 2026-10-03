package org.sawiq.collins.fabric;

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.world.phys.Vec3;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.compat.WorldCanvas;

/** World render hook for Fabric API on 1.21.5 - 1.21.8 (camera-based render context). */
final class FabricWorldRender {

    private FabricWorldRender() {
    }

    static void register(CollinsClient client) {
        WorldRenderEvents.AFTER_ENTITIES.register(context -> {
            if (context.matrixStack() == null || context.consumers() == null) {
                return;
            }
            Vec3 camera = context.camera().getPosition();
            client.renderWorld(new WorldCanvas(context.matrixStack(), context.consumers()), camera.x, camera.y, camera.z);
        });
    }
}
