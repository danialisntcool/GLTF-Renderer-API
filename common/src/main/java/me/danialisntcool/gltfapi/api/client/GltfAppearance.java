package me.danialisntcool.gltfapi.api.client;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Overrides target the material selected by the variant. Indexed entries take precedence over names. */
public record GltfAppearance(String variantName, int variantIndex, GltfMaterialOverride global,
                             Map<String, GltfMaterialOverride> named, Map<Integer, GltfMaterialOverride> indexed) {
    public static final GltfAppearance DEFAULT = new GltfAppearance(null, -1, GltfMaterialOverride.NONE, Map.of(), Map.of());

    public GltfAppearance {
        if (variantIndex < -1 || variantIndex >= 0 && variantName != null) {
            throw new IllegalArgumentException("Select one material variant by name or index");
        }
        Objects.requireNonNull(global);
        named = Map.copyOf(named);
        indexed = Map.copyOf(indexed);
        for (int index : indexed.keySet()) if (index < 0) throw new IllegalArgumentException("Negative material index");
    }

    /** Texture objects supplied by callers can change without a resource reload. */
    public boolean usesExternalTextures() {
        if (external(global)) return true;
        for (var override : named.values()) if (external(override)) return true;
        for (var override : indexed.values()) if (external(override)) return true;
        return false;
    }

    private static boolean external(GltfMaterialOverride override) {
        return override.replacement() != null || !override.textures().isEmpty()
                || override.extensions() != null && override.extensions().textured();
    }

    public GltfAppearance variant(String name) {
        return new GltfAppearance(Objects.requireNonNull(name), -1, global, named, indexed);
    }

    public GltfAppearance variant(int index) {
        if (index < 0) throw new IllegalArgumentException("Negative variant index");
        return new GltfAppearance(null, index, global, named, indexed);
    }

    public GltfAppearance all(GltfMaterialOverride override) {
        return new GltfAppearance(variantName, variantIndex, override, named, indexed);
    }

    public GltfAppearance material(String name, GltfMaterialOverride override) {
        var copy = new HashMap<>(named);
        copy.put(name, override);
        return new GltfAppearance(variantName, variantIndex, global, copy, indexed);
    }

    public GltfAppearance material(int index, GltfMaterialOverride override) {
        var copy = new HashMap<>(indexed);
        copy.put(index, override);
        return new GltfAppearance(variantName, variantIndex, global, named, copy);
    }
}
