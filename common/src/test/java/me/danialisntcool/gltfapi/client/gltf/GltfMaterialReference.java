package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.NativeImage;
import org.lwjgl.opengl.GL12;

// CPU reference for the material baker's GLSL outputs.
final class GltfMaterialReference {
    static float reflectance(GltfMaterialExtensions extensions, float weight, int colorPixel) {
        var specular = extensions.specular();
        float color = 0.2126F * specular.red() * channel(colorPixel, 0) + 0.7152F * specular.green() * channel(colorPixel, 8)
                + 0.0722F * specular.blue() * channel(colorPixel, 16);
        return Math.min(1, extensions.dielectricReflectance() * color) * specular.factor() * weight;
    }

    static int encodeSpecular(float roughness, float metal, float emission, boolean lab) {
        return encodeSpecular(roughness, metal, 0.04F, emission, lab);
    }

    static int encodeSpecular(float roughness, float metal, float reflectance, float emission, boolean lab) {
        int smoothness = Math.round(clamp(1 - roughness) * 255);
        if (!lab) return smoothness | Math.round(clamp(metal) * 255) << 8
                | Math.round(clamp(emission) * 255) << 16 | 0xff000000;
        // LabPBR reserves green values from 230 for metals.
        int green = metal >= 0.5F ? 255
                : Math.min(229, Math.round((reflectance + metal * Math.max(0, 0.9F - reflectance)) * 255));
        return smoothness | green << 8 | Math.round(clamp(emission) * 254) << 24;
    }

    interface PixelSampler {
        int sample(float u, float v);
    }

    static PixelSampler sampler(NativeImage image, GltfTextureInfo info, GltfTextureInfo base, int fallback) {
        if (image == null || info == null) return (u, v) -> fallback;
        if (info.textureCoordinate() != (base == null ? 0 : base.textureCoordinate())) {
            return (u, v) -> fallback;
        }
        if (base != null && (Math.abs(base.scaleX()) < 0.000001F || Math.abs(base.scaleY()) < 0.000001F))
            return (u, v) -> fallback;
        float baseSin = base == null ? 0 : (float) Math.sin(base.rotation());
        float baseCos = base == null ? 1 : (float) Math.cos(base.rotation());
        float sine = (float) Math.sin(info.rotation());
        float cosine = (float) Math.cos(info.rotation());
        int width = image.getWidth();
        int height = image.getHeight();
        return (u, v) -> {
            if (base != null) {
                float x = u - base.offsetX();
                float y = v - base.offsetY();
                u = (baseCos * x - baseSin * y) / base.scaleX();
                v = (baseSin * x + baseCos * y) / base.scaleY();
            }
            float x = u * info.scaleX();
            float y = v * info.scaleY();
            u = wrap(info.offsetX() + cosine * x + sine * y, info.sampler().wrapS());
            v = wrap(info.offsetY() - sine * x + cosine * y, info.sampler().wrapT());
            return image.getPixelRGBA(Math.min(width - 1, (int) (u * width)), Math.min(height - 1, (int) (v * height)));
        };
    }

    static float wrap(float value, int mode) {
        if (mode == GL12.GL_CLAMP_TO_EDGE) return clamp(value);
        if (mode == org.lwjgl.opengl.GL14.GL_MIRRORED_REPEAT) {
            float repeat = value - (float) Math.floor(value / 2) * 2;
            return repeat <= 1 ? repeat : 2 - repeat;
        }
        return value - (float) Math.floor(value);
    }

    private static float channel(int pixel, int shift) { return (pixel >>> shift & 255) / 255.0F; }
    private static float clamp(float value) { return Math.max(0, Math.min(1, value)); }
}
