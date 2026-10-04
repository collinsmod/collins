package org.sawiq.collins.forge.mixin;

import net.minecraft.client.renderer.GameRenderer;
import org.sawiq.collins.forge.ForgeWorldRender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Forge 1.21.1 - 1.21.7 fires no event inside the level render, so screens draw right after it returns. The target
 * names no descriptor because LevelRenderer.renderLevel changes its parameters across these versions.
 */
@Mixin(GameRenderer.class)
abstract class GameRendererMixin {

    @Inject(method = "renderLevel",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel",
                    shift = At.Shift.AFTER))
    private void collins$renderScreens(CallbackInfo callback) {
        ForgeWorldRender.afterLevel();
    }
}
