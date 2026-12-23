package me.danialisntcool.gltfapi.client.gltf;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;

import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

final class GltfMaterialReader {
    static final String CLEARCOAT = "KHR_materials_clearcoat";
    static final String TRANSMISSION = "KHR_materials_transmission";
    static final String VOLUME = "KHR_materials_volume";
    static final String IOR = "KHR_materials_ior";
    static final String SHEEN = "KHR_materials_sheen";
    static final String SPECULAR = "KHR_materials_specular";
    static final String EMISSIVE_STRENGTH = "KHR_materials_emissive_strength";
    private static final Logger LOGGER = LogUtils.getLogger();

    static final class MissingImage extends RuntimeException {
        MissingImage(String texture) {
            super(texture + " has no usable image");
        }
    }

    interface Textures {
        GltfTextureInfo read(JsonObject parent, String name);
    }

    private final ResourceLocation model;
    private final String material;
    private final Set<String> required;
    private final Textures textures;

    GltfMaterialReader(ResourceLocation model, String material, Set<String> required, Textures textures) {
        this.model = model;
        this.material = material;
        this.required = required;
        this.textures = textures;
    }

    GltfMaterialExtensions read(JsonObject definition) {
        if (!definition.has("extensions")) return GltfMaterialExtensions.NONE;
        JsonObject extensions = definition.getAsJsonObject("extensions");
        var result = GltfMaterialExtensions.NONE;
        result = apply(extensions, CLEARCOAT, result, this::clearcoat, GltfMaterialExtensions::withClearcoat);
        result = apply(extensions, TRANSMISSION, result, this::transmission, GltfMaterialExtensions::withTransmission);
        if (result.transmission().factor() > 0) {
            result = apply(extensions, VOLUME, result, this::volume, GltfMaterialExtensions::withVolume);
        }
        result = apply(extensions, IOR, result, this::ior, GltfMaterialExtensions::withIor);
        result = apply(extensions, SHEEN, result, this::sheen, GltfMaterialExtensions::withSheen);
        result = apply(extensions, SPECULAR, result, this::specular, GltfMaterialExtensions::withSpecular);
        return apply(extensions, EMISSIVE_STRENGTH, result, json -> range(json, "emissiveStrength", 1, 0, Float.MAX_VALUE),
                GltfMaterialExtensions::withEmissiveStrength);
    }

    private <T> GltfMaterialExtensions apply(JsonObject extensions, String name, GltfMaterialExtensions target,
                                             Function<JsonObject, T> reader,
                                             java.util.function.BiFunction<GltfMaterialExtensions, T, GltfMaterialExtensions> setter) {
        if (!extensions.has(name)) return target;
        try {
            return setter.apply(target, reader.apply(extensions.getAsJsonObject(name)));
        } catch (MissingImage lost) {
            LOGGER.warn("Drawing material '{}' in {} without {}: {}", material, model, name, lost.getMessage());
            return target;
        } catch (GltfLoadException | IllegalArgumentException | IllegalStateException | ClassCastException
                 | UnsupportedOperationException failure) {
            if (required.contains(name)) {
                throw new GltfLoadException("Invalid " + name + " on material '" + material + "' in " + model, failure);
            }
            LOGGER.warn("Ignoring invalid optional {} on material '{}' in {}: {}", name, material, model, failure.getMessage());
            return target;
        }
    }

    private GltfMaterialExtensions.Clearcoat clearcoat(JsonObject json) {
        float factor = unit(json, "clearcoatFactor", 0);
        if (factor == 0) return GltfMaterialExtensions.Clearcoat.NONE;
        var normal = textures.read(json, "clearcoatNormalTexture");
        return new GltfMaterialExtensions.Clearcoat(factor, textures.read(json, "clearcoatTexture"),
                unit(json, "clearcoatRoughnessFactor", 0), textures.read(json, "clearcoatRoughnessTexture"), normal,
                normal == null ? 1 : number(json.getAsJsonObject("clearcoatNormalTexture"), "scale", 1));
    }

    private GltfMaterialExtensions.Transmission transmission(JsonObject json) {
        float factor = unit(json, "transmissionFactor", 0);
        return factor == 0 ? GltfMaterialExtensions.Transmission.NONE
                : new GltfMaterialExtensions.Transmission(factor, textures.read(json, "transmissionTexture"));
    }

    private GltfMaterialExtensions.Volume volume(JsonObject json) {
        float thickness = range(json, "thicknessFactor", 0, 0, Float.MAX_VALUE);
        if (thickness == 0) return GltfMaterialExtensions.Volume.NONE;
        float distance = json.has("attenuationDistance") ? number(json, "attenuationDistance", 0) : Float.POSITIVE_INFINITY;
        float[] color = color(json, "attenuationColor", 1, 1);
        return new GltfMaterialExtensions.Volume(thickness, textures.read(json, "thicknessTexture"),
                distance, color[0], color[1], color[2]);
    }

    private float ior(JsonObject json) {
        float value = number(json, "ior", GltfMaterialExtensions.DEFAULT_IOR);
        return value == 0 ? 0 : clamp("ior", value, 1, Float.MAX_VALUE);
    }

    private GltfMaterialExtensions.Sheen sheen(JsonObject json) {
        float[] color = color(json, "sheenColorFactor", 0, 1);
        if (color[0] == 0 && color[1] == 0 && color[2] == 0) return GltfMaterialExtensions.Sheen.NONE;
        return new GltfMaterialExtensions.Sheen(color[0], color[1], color[2], textures.read(json, "sheenColorTexture"),
                unit(json, "sheenRoughnessFactor", 0), textures.read(json, "sheenRoughnessTexture"));
    }

    private GltfMaterialExtensions.Specular specular(JsonObject json) {
        float factor = unit(json, "specularFactor", 1);
        float[] color = color(json, "specularColorFactor", 1, Float.MAX_VALUE);
        if (factor == 0) return new GltfMaterialExtensions.Specular(0, color[0], color[1], color[2]);
        return new GltfMaterialExtensions.Specular(factor, textures.read(json, "specularTexture"),
                color[0], color[1], color[2], textures.read(json, "specularColorTexture"));
    }

    private float[] color(JsonObject json, String name, float fallback, float maximum) {
        if (!json.has(name)) return new float[]{fallback, fallback, fallback};
        JsonArray values = json.getAsJsonArray(name);
        if (values.size() != 3) throw new IllegalArgumentException(name + " must contain three values");
        float[] result = new float[3];
        for (int index = 0; index < 3; index++) {
            result[index] = clamp(name, finite(name, values.get(index).getAsFloat()), 0, maximum);
        }
        return result;
    }

    private float unit(JsonObject json, String name, float fallback) {
        return range(json, name, fallback, 0, 1);
    }

    private float range(JsonObject json, String name, float fallback, float minimum, float maximum) {
        return clamp(name, number(json, name, fallback), minimum, maximum);
    }

    private float clamp(String name, float value, float minimum, float maximum) {
        float result = Math.max(minimum, Math.min(maximum, value));
        if (result != value) {
            LOGGER.warn("Clamped {} from {} to {} on material '{}' in {}", name, value, result, material, model);
        }
        return result;
    }

    private static float number(JsonObject json, String name, float fallback) {
        return json.has(name) ? finite(name, json.get(name).getAsFloat()) : fallback;
    }

    private static float finite(String name, float value) {
        if (!Float.isFinite(value)) throw new IllegalArgumentException("Non-finite value in " + name);
        return value;
    }
}
