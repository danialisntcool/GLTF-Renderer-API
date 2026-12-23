package me.danialisntcool.gltfapi.client.gltf;

import net.minecraft.resources.ResourceLocation;

public record GltfTextureInfo(
        ResourceLocation texture,
        int textureCoordinate,
        float offsetX,
        float offsetY,
        float scaleX,
        float scaleY,
        float rotation,
        GltfSampler sampler
) {
    boolean sameMapping(GltfTextureInfo other) {
        return other != null && textureCoordinate == other.textureCoordinate
                && offsetX == other.offsetX && offsetY == other.offsetY
                && scaleX == other.scaleX && scaleY == other.scaleY && rotation == other.rotation;
    }

    // The GLSL sample in the text of KHR_texture_transform turns the other way than the example below it and all viewers.
    float[] transformedCoordinates(float[] source) {
        if (offsetX == 0 && offsetY == 0 && scaleX == 1 && scaleY == 1 && rotation == 0) return source;
        float[] transformed = new float[source.length];
        float sine = (float) Math.sin(rotation);
        float cosine = (float) Math.cos(rotation);
        for (int offset = 0; offset < source.length; offset += 2) {
            float u = source[offset] * scaleX;
            float v = source[offset + 1] * scaleY;
            transformed[offset] = offsetX + cosine * u + sine * v;
            transformed[offset + 1] = offsetY - sine * u + cosine * v;
        }
        return transformed;
    }
}
