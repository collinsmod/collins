package org.sawiq.collins.forge.mixin;

import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.sawiq.collins.forge.ForgeWorldRender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Forge on 26.x has no event that hands out the frame's submit collector, so screens join vanilla's own feature
 * submission here, the same place Fabric API fires its collect-submits event.
 */
@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {

    @Inject(method = "submitFeatures", at = @At("HEAD"))
    private void collins$submitScreens(LevelRenderState state, SubmitNodeCollector collector, boolean translucent,
                                       CallbackInfo callback) {
        ForgeWorldRender.submit(state, collector);
    }
}
