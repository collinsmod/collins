package org.sawiq.collins.mc.compat;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.nio.ByteBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.resources.Identifier;

/**
 * An RGBA texture Collins owns and fills itself, registered with the texture manager under an id so render types
 * can name it (26.4 replaced DynamicTexture with texture providers). Render thread only.
 */
final class ExternalTexture implements TextureHandle, AutoCloseable {

    private final Identifier id;
    private final GpuTexture texture;
    private final GpuTextureView view;
    private final int width;
    private final int height;

    ExternalTexture(Identifier id, String label, int width, int height) {
        this.id = id;
        this.width = width;
        this.height = height;
        this.texture = RenderSystem.getDevice().createTexture(() -> label,
                GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
        this.view = RenderSystem.getDevice().createTextureView(texture);
        Minecraft.getInstance().getTextureManager().registerProvider(id, new ExternalTextureProvider(this, (name, path) -> { }));
    }

    @Override
    public GpuTextureView textureView() {
        return view;
    }

    @Override
    public GpuSampler sampler() {
        return RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
    }

    /** {@code pixels} holds {@code width * height} packed RGBA pixels. */
    void write(ByteBuffer pixels) {
        RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, pixels, 0, 0, 0, 0, width, height);
    }

    @Override
    public void close() {
        Minecraft.getInstance().getTextureManager().release(id);
        view.close();
        texture.close();
    }
}
