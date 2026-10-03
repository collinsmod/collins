package org.sawiq.collins.neoforge;

import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.compat.WorldCanvas;

/** World render hook for NeoForge on 26.1+: screens are submitted with the frame's other features. */
final class NeoForgeWorldRender {

    private NeoForgeWorldRender() {
    }

    static void register(IEventBus bus, CollinsClient client) {
        bus.addListener((SubmitCustomGeometryEvent event) -> {
            Vec3 camera = event.getLevelRenderState().cameraRenderState.pos;
            client.renderWorld(new WorldCanvas(event.getPoseStack(), event.getSubmitNodeCollector()), camera.x, camera.y, camera.z);
        });
    }
}
