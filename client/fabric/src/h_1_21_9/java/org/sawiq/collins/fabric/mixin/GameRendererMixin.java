package org.sawiq.collins.fabric.mixin;

import net.minecraft.client.renderer.GameRenderer;
import org.sawiq.collins.fabric.FabricWorldRender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Draws screens right after the level render on 1.21.9, where Fabric API offers no hook for it. The target carries
 * its full descriptor so Loom can remap it for the obfuscated release jar.
 */
@Mixin(GameRenderer.class)
abstract class GameRendererMixin {

    @Inject(method = "renderLevel",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel("
                    + "Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;Lnet/minecraft/client/DeltaTracker;Z"
                    + "Lnet/minecraft/client/Camera;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;"
                    + "Lcom/mojang/blaze3d/buffers/GpuBufferSlice;Lorg/joml/Vector4f;Z)V",
                    shift = At.Shift.AFTER))
    private void collins$renderScreens(CallbackInfo callback) {
        FabricWorldRender.afterLevel();
    }
}
