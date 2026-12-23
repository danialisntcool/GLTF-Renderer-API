package me.danialisntcool.gltfapi.client.gltf;

import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.server.packs.resources.ResourceManager;
import org.lwjgl.opengl.EXTTextureSRGBDecode;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

final class GltfUploadedTexture extends AbstractTexture {
    private final boolean srgb;
    private final boolean mipmaps;
    private final GltfSampler sampler;

    private GltfUploadedTexture detail;
    private boolean decoding = true;

    GltfUploadedTexture(boolean srgb, boolean mipmaps, GltfSampler sampler) {
        this.srgb = srgb;
        this.mipmaps = mipmaps;
        this.sampler = sampler;
    }

    static void generateMipmaps(int width, int height) {
        int lastLevel = 31 - Integer.numberOfLeadingZeros(Math.max(width, height));
        // Minecraft clamps both the allocated levels and the sampler LOD to zero on base-only uploads.
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, lastLevel);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LOD, lastLevel);
        if (lastLevel > 0) GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
    }

    @Override
    public int getId() {
        return detail == null ? super.getId() : detail.getId();
    }

    // This mod's shaders read linear light. Entity shaders and shader packs expect the stored values.
    void decode(boolean linear) {
        if (detail != null) {
            detail.decode(linear);
            return;
        }
        if (!srgb || decoding == linear || !GL.getCapabilities().GL_EXT_texture_sRGB_decode) return;
        GltfNativeState.beforeBind(com.mojang.blaze3d.platform.GlStateManager._getActiveTexture() - org.lwjgl.opengl.GL13.GL_TEXTURE0);
        bind();
        control(linear);
        decoding = linear;
        GltfModelShader.forgetTextures();
    }

    private static void control(boolean linear) {
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, EXTTextureSRGBDecode.GL_TEXTURE_SRGB_DECODE_EXT,
                linear ? EXTTextureSRGBDecode.GL_DECODE_EXT : EXTTextureSRGBDecode.GL_SKIP_DECODE_EXT);
    }

    void setDetail(GltfUploadedTexture replacement) {
        if (detail != null) detail.close();
        detail = replacement;
    }

    @Override
    public void setFilter(boolean blur, boolean mipmap) {
        // RenderType requests vanilla filtering even when this texture has its own glTF sampler.
        decode(false);
        bind();
        sampler.apply(hasMipmaps());
    }

    @Override
    public void load(ResourceManager resources) {
    }

    boolean decodesSrgb() {
        return detail == null ? srgb : detail.decodesSrgb();
    }

    boolean hasMipmaps() {
        return detail == null ? mipmaps : detail.hasMipmaps();
    }

    @Override
    public void close() {
        setDetail(null);
        releaseId();
    }
}
