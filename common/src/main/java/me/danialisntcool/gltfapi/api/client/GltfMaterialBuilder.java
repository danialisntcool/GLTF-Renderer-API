package me.danialisntcool.gltfapi.api.client;

import me.danialisntcool.gltfapi.client.gltf.GltfMaterial;
import me.danialisntcool.gltfapi.client.gltf.GltfMaterialExtensions;
import me.danialisntcool.gltfapi.client.gltf.GltfSampler;
import me.danialisntcool.gltfapi.client.gltf.GltfTextureInfo;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;

public final class GltfMaterialBuilder {
    private GltfTextureInfo baseColorTexture, metallicRoughnessTexture, normalTexture, occlusionTexture, emissiveTexture;
    private float red = 1, green = 1, blue = 1, alpha = 1;
    private float metallic, roughness = 1, normalScale = 1, occlusionStrength = 1;
    private float emissiveRed, emissiveGreen, emissiveBlue;
    private GltfMaterial.AlphaMode alphaMode = GltfMaterial.AlphaMode.OPAQUE;
    private float alphaCutoff = 0.5F;
    private boolean doubleSided, unlit;
    private GltfMaterialExtensions extensions = GltfMaterialExtensions.NONE;

    private GltfMaterialBuilder() {
    }

    public static GltfMaterialBuilder create() {
        return new GltfMaterialBuilder();
    }

    public static GltfMaterialBuilder from(GltfMaterial material) {
        var builder = new GltfMaterialBuilder();
        builder.baseColorTexture = material.baseColorTexture();
        builder.metallicRoughnessTexture = material.metallicRoughnessTexture();
        builder.normalTexture = material.normalTexture();
        builder.occlusionTexture = material.occlusionTexture();
        builder.emissiveTexture = material.emissiveTexture();
        builder.extensions = material.extensions();
        builder.doubleSided = material.doubleSided();
        builder.unlit = material.unlit();
        builder.alphaMode = material.alphaMode();
        builder.alphaCutoff = material.alphaCutoff();
        builder.normalScale = material.normalScale();
        builder.occlusionStrength = material.occlusionStrength();
        return builder.baseColor(material.red(), material.green(), material.blue(), material.alpha())
                .metallicRoughness(material.metallicFactor(), material.roughnessFactor())
                .emissive(material.emissiveRed(), material.emissiveGreen(), material.emissiveBlue());
    }

    private static GltfTextureInfo texture(ResourceLocation id) {
        return id == null ? null : new GltfTextureInfo(id, 0, 0, 0, 1, 1, 0, GltfSampler.DEFAULT);
    }

    // Factors are linear light, as in glTF files.
    public GltfMaterialBuilder baseColor(float red, float green, float blue, float alpha) {
        this.red = red;
        this.green = green;
        this.blue = blue;
        this.alpha = alpha;
        return this;
    }

    public GltfMaterialBuilder baseColorTexture(ResourceLocation id) {
        return baseColorTexture(texture(id));
    }

    public GltfMaterialBuilder baseColorTexture(GltfTextureInfo texture) {
        baseColorTexture = texture;
        return this;
    }

    public GltfMaterialBuilder metallicRoughness(float metallic, float roughness) {
        this.metallic = metallic;
        this.roughness = roughness;
        return this;
    }

    public GltfMaterialBuilder metallicRoughnessTexture(ResourceLocation id) {
        return metallicRoughnessTexture(texture(id));
    }

    public GltfMaterialBuilder metallicRoughnessTexture(GltfTextureInfo texture) {
        metallicRoughnessTexture = texture;
        return this;
    }

    public GltfMaterialBuilder normalTexture(ResourceLocation id, float scale) {
        return normalTexture(texture(id), scale);
    }

    public GltfMaterialBuilder normalTexture(GltfTextureInfo texture, float scale) {
        normalTexture = texture;
        normalScale = scale;
        return this;
    }

    public GltfMaterialBuilder occlusionTexture(ResourceLocation id, float strength) {
        return occlusionTexture(texture(id), strength);
    }

    public GltfMaterialBuilder occlusionTexture(GltfTextureInfo texture, float strength) {
        occlusionTexture = texture;
        occlusionStrength = strength;
        return this;
    }

    public GltfMaterialBuilder emissive(float red, float green, float blue) {
        emissiveRed = red;
        emissiveGreen = green;
        emissiveBlue = blue;
        return this;
    }

    // The map is multiplied by the emissive colour, which is black by default.
    public GltfMaterialBuilder emissiveTexture(ResourceLocation id) {
        return emissiveTexture(texture(id));
    }

    public GltfMaterialBuilder emissiveTexture(GltfTextureInfo texture) {
        emissiveTexture = texture;
        return this;
    }

    public GltfMaterialBuilder opaque() {
        alphaMode = GltfMaterial.AlphaMode.OPAQUE;
        return this;
    }

    public GltfMaterialBuilder cutout(float cutoff) {
        alphaMode = GltfMaterial.AlphaMode.MASK;
        alphaCutoff = cutoff;
        return this;
    }

    public GltfMaterialBuilder blended() {
        alphaMode = GltfMaterial.AlphaMode.BLEND;
        return this;
    }

    public GltfMaterialBuilder doubleSided(boolean value) {
        doubleSided = value;
        return this;
    }

    public GltfMaterialBuilder unlit(boolean value) {
        unlit = value;
        return this;
    }

    public GltfMaterialBuilder extensions(GltfMaterialExtensions value) {
        extensions = Objects.requireNonNull(value);
        return this;
    }

    public GltfMaterial build() {
        return new GltfMaterial(baseColorTexture, metallicRoughnessTexture, normalTexture, occlusionTexture, emissiveTexture,
                red, green, blue, alpha, metallic, roughness, normalScale, occlusionStrength,
                emissiveRed, emissiveGreen, emissiveBlue, alphaMode, alphaCutoff, doubleSided, unlit, extensions);
    }
}
