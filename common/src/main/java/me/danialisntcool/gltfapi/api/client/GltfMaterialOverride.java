package me.danialisntcool.gltfapi.api.client;

import me.danialisntcool.gltfapi.client.gltf.GltfMaterial;
import me.danialisntcool.gltfapi.client.gltf.GltfMaterialExtensions;
import me.danialisntcool.gltfapi.client.gltf.GltfSampler;
import me.danialisntcool.gltfapi.client.gltf.GltfTextureInfo;
import net.minecraft.resources.ResourceLocation;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

// Order: replacement material, extensions, textures, tint, emissive factors.
public record GltfMaterialOverride(GltfMaterial replacement, Map<Slot, ResourceLocation> textures,
                                   Color tint, Color emissive, GltfMaterialExtensions extensions) {
    // Layer slots take effect when the material enables that layer.
    public enum Slot { BASE_COLOR, METALLIC_ROUGHNESS, NORMAL, OCCLUSION, EMISSIVE,
        CLEARCOAT, CLEARCOAT_ROUGHNESS, CLEARCOAT_NORMAL, TRANSMISSION, THICKNESS,
        SHEEN_COLOR, SHEEN_ROUGHNESS, SPECULAR, SPECULAR_COLOR }

    public GltfMaterialOverride(GltfMaterial replacement, Map<Slot, ResourceLocation> textures, Color tint, Color emissive) {
        this(replacement, textures, tint, emissive, null);
    }

    public record Color(float red, float green, float blue, float alpha) {
        public Color {
            if (!(red >= 0 && red <= 1 && green >= 0 && green <= 1 && blue >= 0 && blue <= 1
                    && alpha >= 0 && alpha <= 1)) throw new IllegalArgumentException("Expected color channels in [0, 1]");
        }
    }

    public static final GltfMaterialOverride NONE = new GltfMaterialOverride(null, Map.of(), null, null);

    public GltfMaterialOverride {
        textures = Map.copyOf(textures);
    }

    public GltfMaterialOverride replaceWith(GltfMaterial material) {
        return new GltfMaterialOverride(Objects.requireNonNull(material), textures, tint, emissive, extensions);
    }

    public GltfMaterialOverride extensions(GltfMaterialExtensions extensions) {
        return new GltfMaterialOverride(replacement, textures, tint, emissive, Objects.requireNonNull(extensions));
    }

    public GltfMaterialOverride texture(Slot slot, ResourceLocation texture) {
        var result = new EnumMap<Slot, ResourceLocation>(Slot.class);
        result.putAll(textures);
        result.put(slot, Objects.requireNonNull(texture));
        return new GltfMaterialOverride(replacement, result, tint, emissive, extensions);
    }

    public GltfMaterialOverride tint(float red, float green, float blue, float alpha) {
        return new GltfMaterialOverride(replacement, textures, new Color(red, green, blue, alpha), emissive, extensions);
    }

    public GltfMaterialOverride emissive(float red, float green, float blue) {
        return new GltfMaterialOverride(replacement, textures, tint, new Color(red, green, blue, 1), extensions);
    }

    private GltfTextureInfo textureInfo(Slot slot, GltfTextureInfo source) {
        ResourceLocation texture = textures.get(slot);
        if (texture == null) return source;
        if (source == null) return new GltfTextureInfo(texture, 0, 0, 0, 1, 1, 0, GltfSampler.DEFAULT);
        return new GltfTextureInfo(texture, source.textureCoordinate(), source.offsetX(), source.offsetY(),
                source.scaleX(), source.scaleY(), source.rotation(), source.sampler());
    }

    private GltfMaterialExtensions layers(GltfMaterialExtensions e) {
        if (textures.isEmpty()) return e;
        var coat = e.clearcoat();
        var sheen = e.sheen();
        var specular = e.specular();
        var volume = e.volume();
        return new GltfMaterialExtensions(new GltfMaterialExtensions.Clearcoat(coat.factor(),
                textureInfo(Slot.CLEARCOAT, coat.texture()), coat.roughness(),
                textureInfo(Slot.CLEARCOAT_ROUGHNESS, coat.roughnessTexture()),
                textureInfo(Slot.CLEARCOAT_NORMAL, coat.normalTexture()), coat.normalScale()),
                new GltfMaterialExtensions.Transmission(e.transmission().factor(),
                        textureInfo(Slot.TRANSMISSION, e.transmission().texture())),
                new GltfMaterialExtensions.Volume(volume.thickness(), textureInfo(Slot.THICKNESS, volume.thicknessTexture()),
                        volume.attenuationDistance(), volume.attenuationRed(), volume.attenuationGreen(), volume.attenuationBlue()),
                e.ior(), new GltfMaterialExtensions.Sheen(sheen.red(), sheen.green(), sheen.blue(),
                textureInfo(Slot.SHEEN_COLOR, sheen.colorTexture()), sheen.roughness(),
                textureInfo(Slot.SHEEN_ROUGHNESS, sheen.roughnessTexture())),
                new GltfMaterialExtensions.Specular(specular.factor(), textureInfo(Slot.SPECULAR, specular.texture()),
                        specular.red(), specular.green(), specular.blue(), textureInfo(Slot.SPECULAR_COLOR, specular.colorTexture())),
                e.emissiveStrength());
    }

    public GltfMaterial apply(GltfMaterial original) {
        GltfMaterial m = replacement == null ? original : replacement;
        if (extensions != null && !extensions.equals(m.extensions())) m = m.withExtensions(extensions);
        if (textures.isEmpty() && tint == null && emissive == null) return m;
        var mode = tint != null && tint.alpha < 1 ? GltfMaterial.AlphaMode.BLEND : m.alphaMode();
        return new GltfMaterial(textureInfo(Slot.BASE_COLOR, m.baseColorTexture()),
                textureInfo(Slot.METALLIC_ROUGHNESS, m.metallicRoughnessTexture()),
                textureInfo(Slot.NORMAL, m.normalTexture()), textureInfo(Slot.OCCLUSION, m.occlusionTexture()),
                textureInfo(Slot.EMISSIVE, m.emissiveTexture()),
                tint == null ? m.red() : m.red() * tint.red, tint == null ? m.green() : m.green() * tint.green,
                tint == null ? m.blue() : m.blue() * tint.blue, tint == null ? m.alpha() : m.alpha() * tint.alpha,
                m.metallicFactor(), m.roughnessFactor(), m.normalScale(), m.occlusionStrength(),
                emissive == null ? m.emissiveRed() : emissive.red, emissive == null ? m.emissiveGreen() : emissive.green,
                emissive == null ? m.emissiveBlue() : emissive.blue, mode, m.alphaCutoff(), m.doubleSided(), m.unlit(),
                layers(m.extensions()));
    }
}
