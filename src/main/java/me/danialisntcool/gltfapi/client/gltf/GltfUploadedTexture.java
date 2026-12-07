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

    private GltfUploadedTexture(boolean srgb, boolean mipmaps) {
        this.srgb = srgb;
        this.mipmaps = mipmaps;
    }

    static GltfUploadedTexture upload(NativeImage image) {
        RenderSystem.assertOnRenderThreadOrInit();
        GltfUploadedTexture texture = new GltfUploadedTexture(false, true);
        try {
            TextureUtil.prepareImage(texture.getId(), image.getWidth(), image.getHeight());
            image.upload(0, 0, 0, false);
            int lastLevel = 31 - Integer.numberOfLeadingZeros(Math.max(image.getWidth(), image.getHeight()));
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, lastLevel);
            GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
            return texture;
        } catch (RuntimeException | LinkageError failure) {
            texture.close();
            throw failure;
        }
    }

    static GltfUploadedTexture upload(KtxImage image) throws IOException {
        RenderSystem.assertOnRenderThreadOrInit();
        GltfUploadedTexture texture = new GltfUploadedTexture(image.decodesSrgb(), image.hasMipmaps());
        texture.id = image.upload2D();
        return texture;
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
