package me.danialisntcool.gltfapi.client.gltf;

import java.util.Objects;

public record GltfMaterial(
        GltfTextureInfo baseColorTexture,
        GltfTextureInfo metallicRoughnessTexture,
        GltfTextureInfo normalTexture,
        GltfTextureInfo occlusionTexture,
        GltfTextureInfo emissiveTexture,
        float red,
        float green,
        float blue,
        float alpha,
        float metallicFactor,
        float roughnessFactor,
        float normalScale,
        float occlusionStrength,
        float emissiveRed,
        float emissiveGreen,
        float emissiveBlue,
        AlphaMode alphaMode,
        float alphaCutoff,
        boolean doubleSided,
        boolean unlit,
        GltfMaterialExtensions extensions
) {
    static final int MAX_UV_SETS = 4;
    static final net.minecraft.resources.ResourceLocation MISSING_TEXTURE =
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("minecraft", "missingno");
    private static final float SHADER_PACK_TRANSMISSION = 0.85F;

    public GltfMaterial {
        Objects.requireNonNull(extensions);
    }

    public GltfMaterial(GltfTextureInfo baseColorTexture, GltfTextureInfo metallicRoughnessTexture,
                        GltfTextureInfo normalTexture, GltfTextureInfo occlusionTexture, GltfTextureInfo emissiveTexture,
                        float red, float green, float blue, float alpha, float metallicFactor, float roughnessFactor,
                        float normalScale, float occlusionStrength, float emissiveRed, float emissiveGreen,
                        float emissiveBlue, AlphaMode alphaMode, float alphaCutoff, boolean doubleSided, boolean unlit) {
        this(baseColorTexture, metallicRoughnessTexture, normalTexture, occlusionTexture, emissiveTexture,
                red, green, blue, alpha, metallicFactor, roughnessFactor, normalScale, occlusionStrength,
                emissiveRed, emissiveGreen, emissiveBlue, alphaMode, alphaCutoff, doubleSided, unlit,
                GltfMaterialExtensions.NONE);
    }

    public GltfMaterial withExtensions(GltfMaterialExtensions value) {
        return new GltfMaterial(baseColorTexture, metallicRoughnessTexture, normalTexture, occlusionTexture, emissiveTexture,
                red, green, blue, alpha, metallicFactor, roughnessFactor, normalScale, occlusionStrength,
                emissiveRed, emissiveGreen, emissiveBlue, alphaMode, alphaCutoff, doubleSided, unlit, value);
    }

    boolean glows() {
        return !unlit && extensions.emissiveStrength() > 0 && (emissiveRed > 0 || emissiveGreen > 0 || emissiveBlue > 0);
    }

    boolean packedOcclusion() {
        return metallicRoughnessTexture != null && metallicRoughnessTexture.equals(occlusionTexture);
    }

    boolean transmissive() {
        return extensions.transmission().factor() > 0 && !unlit
                && (metallicFactor < 1 || metallicRoughnessTexture != null);
    }

    boolean blends(boolean sceneColor) {
        return alphaMode == AlphaMode.BLEND || !sceneColor && transmissive();
    }

    boolean layered() {
        return !unlit && extensions.layered();
    }

    boolean normalMapped() {
        return !unlit && (normalTexture != null || extensions.texture(GltfMaterialExtensions.CLEARCOAT_NORMAL) != null);
    }

    boolean usesAdditionalUvs() {
        if (additional(baseColorTexture)) return true;
        if (unlit) return false;
        if (additional(metallicRoughnessTexture) || additional(normalTexture) || additional(occlusionTexture)
                || additional(emissiveTexture)) return true;
        for (int slot = 0; slot < GltfMaterialExtensions.TEXTURES; slot++) {
            if (additional(extensions.texture(slot))) return true;
        }
        return false;
    }

    private static boolean additional(GltfTextureInfo info) {
        return info != null && info.textureCoordinate() > 1;
    }

    // Entity shaders have no transmission input. Glass keeps some coverage there so highlights stay visible.
    float compatibleAlpha() {
        if (!transmissive() || extensions.transmission().texture() != null) return alpha;
        var volume = extensions.volume();
        float passed = (absorbed(volume.attenuationRed()) + absorbed(volume.attenuationGreen())
                + absorbed(volume.attenuationBlue())) / 3;
        return alpha * (1 - SHADER_PACK_TRANSMISSION * extensions.transmission().factor() * passed);
    }

    private static final float[] SRGB = new float[4097];

    static {
        for (int i = 0; i < SRGB.length; i++) {
            double value = i / 4096.0;
            double encoded = value <= 0.0031308 ? value * 12.92 : 1.055 * Math.pow(value, 1 / 2.4) - 0.055;
            SRGB[i] = Math.round(encoded * 255) / 255f;
        }
    }

    static float srgb(float linear) {
        if (linear >= 1) return 1;
        if (linear <= 0) return 0;
        return SRGB[Math.round(linear * 4096)];
    }

    float compatibleRed() {
        return red * tint(extensions.volume().attenuationRed());
    }

    float compatibleGreen() {
        return green * tint(extensions.volume().attenuationGreen());
    }

    float compatibleBlue() {
        return blue * tint(extensions.volume().attenuationBlue());
    }

    private float tint(float color) {
        return transmissive() ? 1 - extensions.transmission().factor() * (1 - absorbed(color)) : 1;
    }

    private float absorbed(float color) {
        var volume = extensions.volume();
        if (volume.thickness() == 0 || color == 1) return 1;
        return (float) Math.exp(-GltfMaterialExtensions.Volume.absorption(color, volume.attenuationDistance()) * volume.thickness());
    }

    float compatibleCoverage(float transmissionTexel) {
        return transmissive() && extensions.transmission().texture() != null
                ? 1 - SHADER_PACK_TRANSMISSION * extensions.transmission().factor() * transmissionTexel : 1;
    }

    public enum AlphaMode {
        OPAQUE,
        MASK,
        BLEND
    }
}
