package org.sawiq.collins.mc.compat;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;

/** What a loader hands over for drawing into the world this frame (1.21.5 - 1.21.8: pose stack and buffer source). */
public record WorldCanvas(PoseStack poses, MultiBufferSource buffers) {
}
