package me.danialisntcool.gltfapi.client.gltf;

import java.util.Locale;

import static me.danialisntcool.gltfapi.client.gltf.GltfMaterialExtensions.*;

public enum GltfChannel {
    FINAL, BASE_COLOR, ALPHA, METALLIC, ROUGHNESS, NORMAL, OCCLUSION, EMISSIVE, VERTEX_COLOR, CLEARCOAT, CLEARCOAT_ROUGHNESS,
    CLEARCOAT_NORMAL, TRANSMISSION, THICKNESS, SHEEN_COLOR, SHEEN_ROUGHNESS, SPECULAR, SPECULAR_COLOR, UV;

    public enum Source { MAP, FACTOR, MESH, OFF, UNUSED_MAP }

    public record Reading(String value, Source source, GltfTextureInfo texture) {
    }

    public String key() {
        return "gltf_renderer_api.channel." + name().toLowerCase(Locale.ROOT);
    }

    // Red, green, blue or alpha when only one component of the map is read.
    public String component() {
        return switch (this) {
            case OCCLUSION, CLEARCOAT, TRANSMISSION -> "red";
            case ROUGHNESS, CLEARCOAT_ROUGHNESS, THICKNESS -> "green";
            case METALLIC -> "blue";
            case ALPHA, SHEEN_ROUGHNESS, SPECULAR -> "alpha";
            default -> null;
        };
    }

    public Reading read(GltfMaterial material) {
        var ext = material.extensions();
        return switch (this) {
            case FINAL, VERTEX_COLOR, UV -> new Reading("", Source.MESH, null);
            case BASE_COLOR -> reading(color(material.red(), material.green(), material.blue()), true, material.baseColorTexture());
            case ALPHA -> material.alphaMode() == GltfMaterial.AlphaMode.OPAQUE ? new Reading("1", Source.OFF, null)
                    : reading(number(material.alpha()), true, material.baseColorTexture());
            case METALLIC -> reading(number(material.metallicFactor()), material.metallicFactor() > 0, material.metallicRoughnessTexture());
            case ROUGHNESS -> reading(number(material.roughnessFactor()), true, material.metallicRoughnessTexture());
            case NORMAL -> material.normalTexture() == null ? new Reading("", Source.MESH, null)
                    : reading(number(material.normalScale()), true, material.normalTexture());
            case OCCLUSION -> material.occlusionTexture() == null ? new Reading("1", Source.OFF, null)
                    : reading(number(material.occlusionStrength()), material.occlusionStrength() > 0, material.occlusionTexture());
            case EMISSIVE -> {
                float strength = ext.emissiveStrength();
                yield reading(color(material.emissiveRed() * strength, material.emissiveGreen() * strength, material.emissiveBlue() * strength),
                        material.emissiveRed() + material.emissiveGreen() + material.emissiveBlue() > 0, material.emissiveTexture());
            }
            case CLEARCOAT -> reading(number(ext.clearcoat().factor()), ext.clearcoat().factor() > 0, ext.texture(GltfMaterialExtensions.CLEARCOAT));
            case CLEARCOAT_ROUGHNESS -> reading(number(ext.clearcoat().roughness()), ext.clearcoat().factor() > 0,
                    ext.texture(GltfMaterialExtensions.CLEARCOAT_ROUGHNESS));
            case CLEARCOAT_NORMAL -> ext.clearcoat().factor() == 0 ? new Reading("", Source.OFF, null)
                    : ext.clearcoat().normalTexture() == null ? new Reading("", Source.MESH, null)
                    : reading(number(ext.clearcoat().normalScale()), true, ext.clearcoat().normalTexture());
            case TRANSMISSION -> reading(number(ext.transmission().factor()), material.transmissive(), ext.texture(GltfMaterialExtensions.TRANSMISSION));
            case THICKNESS -> reading(number(ext.volume().thickness()), material.transmissive() && ext.volume().thickness() > 0,
                    ext.texture(GltfMaterialExtensions.THICKNESS));
            case SHEEN_COLOR -> reading(color(ext.sheen().red(), ext.sheen().green(), ext.sheen().blue()), ext.sheen().active(),
                    ext.texture(GltfMaterialExtensions.SHEEN_COLOR));
            case SHEEN_ROUGHNESS -> reading(number(ext.sheen().roughness()), ext.sheen().active(), ext.texture(GltfMaterialExtensions.SHEEN_ROUGHNESS));
            case SPECULAR -> reading(number(ext.specular().factor()), ext.specular().factor() > 0, ext.texture(GltfMaterialExtensions.SPECULAR));
            case SPECULAR_COLOR -> reading(color(ext.specular().red(), ext.specular().green(), ext.specular().blue()), ext.specular().factor() > 0,
                    ext.texture(GltfMaterialExtensions.SPECULAR_COLOR));
        };
    }

    private static Reading reading(String value, boolean active, GltfTextureInfo texture) {
        Source source = !active ? texture == null ? Source.OFF : Source.UNUSED_MAP : texture == null ? Source.FACTOR : Source.MAP;
        return new Reading(value, source, texture);
    }

    private static String number(float value) {
        return String.format(Locale.ROOT, "%.3g", value).replaceAll("(\\.\\d*?)0+$", "$1").replaceAll("\\.$", "");
    }

    private static String color(float red, float green, float blue) {
        return number(red) + ", " + number(green) + ", " + number(blue);
    }
}