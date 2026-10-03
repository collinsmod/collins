package org.sawiq.collins.mc.compat;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;

/** What a loader hands over for drawing into the world this frame (26.1+: pose stack and submit collector). */
public record WorldCanvas(PoseStack poses, SubmitNodeCollector collector) {
}
