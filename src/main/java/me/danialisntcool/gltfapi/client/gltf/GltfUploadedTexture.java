package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.server.packs.resources.ResourceManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

import java.io.IOException;

final class GltfUploadedTexture extends AbstractTexture {
    private final boolean srgb;
    private final boolean mipmaps;
    private final GltfSampler sampler;

    private GltfUploadedTexture(boolean srgb, boolean mipmaps, GltfSampler sampler) {
        this.srgb = srgb;
        this.mipmaps = mipmaps;
        this.sampler = sampler;
    }

    static GltfUploadedTexture upload(NativeImage image, GltfSampler sampler) {
        RenderSystem.assertOnRenderThreadOrInit();
        GltfUploadedTexture texture = new GltfUploadedTexture(false, sampler.usesMipmaps(), sampler);
        try {
            TextureUtil.prepareImage(texture.getId(), image.getWidth(), image.getHeight());
            image.upload(0, 0, 0, false);
            if (texture.mipmaps) generateMipmaps(image.getWidth(), image.getHeight());
            sampler.apply(texture.mipmaps);
            return texture;
        } catch (RuntimeException | LinkageError failure) {
            texture.close();
            throw failure;
        }
    }

    static void generateMipmaps(int width, int height) {
        int lastLevel = 31 - Integer.numberOfLeadingZeros(Math.max(width, height));
        // Minecraft clamps both the allocated levels and the sampler LOD to zero on base-only uploads.
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, lastLevel);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LOD, lastLevel);
        if (lastLevel > 0) GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
    }

    static GltfUploadedTexture upload(KtxImage image, GltfSampler sampler) throws IOException {
        RenderSystem.assertOnRenderThreadOrInit();
        GltfUploadedTexture texture = new GltfUploadedTexture(image.decodesSrgb(), image.hasMipmaps(), sampler);
        texture.id = image.upload2D();
        try {
            texture.bind();
            sampler.apply(texture.mipmaps);
            return texture;
        } catch (RuntimeException | LinkageError failure) {
            texture.close();
            throw failure;
        }
    }

    @Override
    public void setFilter(boolean blur, boolean mipmap) {
        // RenderType requests vanilla filtering even when this texture has its own glTF sampler.
        bind();
        sampler.apply(mipmaps);
    }

    @Override
    public void load(ResourceManager resources) {
    }

    boolean decodesSrgb() {
        return srgb;
    }

    boolean hasMipmaps() {
        return mipmaps;
    }

    @Override
    public void close() {
        releaseId();
    }
}
