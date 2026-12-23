package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.api.client.GltfAppearance;
import me.danialisntcool.gltfapi.api.client.GltfMaterialOverride;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

final class GltfMaterialLibrary {
    record Selection(List<GltfPrimitive> primitives, boolean blended, boolean transmissive) {}

    private final List<String> names;
    private final List<String> variants;
    private final Map<GltfMaterial, Integer> indices = new IdentityHashMap<>();
    private final Map<Integer, GltfMaterial> available;
    private final Map<GltfPrimitive, Map<Integer, GltfMaterial>> mappings;
    private final Map<GltfAppearance, Selection> cache = new LinkedHashMap<>(16, 0.75f, true);

    GltfMaterialLibrary(List<String> names, List<String> variants, Map<Integer, GltfMaterial> available,
                        Map<GltfPrimitive, Map<Integer, GltfMaterial>> mappings) {
        this.names = List.copyOf(names);
        this.variants = List.copyOf(variants);
        this.available = Map.copyOf(available);
        this.mappings = Map.copyOf(mappings);
        available.forEach((index, material) -> indices.put(material, index));
    }

    List<String> names() {
        return names;
    }

    List<String> variants() {
        return variants;
    }

    java.util.Collection<GltfMaterial> available() {
        return available.values();
    }

    Optional<GltfMaterial> material(int index) {
        return Optional.ofNullable(available.get(index));
    }

    Selection select(GltfModel model, List<GltfPrimitive> primitives, GltfAppearance appearance) {
        Selection found = cache.get(appearance);
        if (found != null) return found;
        int variant = appearance.variantIndex();
        if (appearance.variantName() != null) {
            variant = variants.indexOf(appearance.variantName());
            if (variant < 0) model.missing("variant", appearance.variantName());
        }
        if (variant >= variants.size()) {
            model.missing("variant index", Integer.toString(variant));
            variant = -1;
        }

        var selected = new ArrayList<GltfPrimitive>(primitives.size());
        var owners = new IdentityHashMap<GltfPrimitive, GltfPrimitive>();
        var resolved = new IdentityHashMap<GltfMaterial, GltfMaterial>();
        boolean blended = false;
        boolean transmissive = false;
        for (GltfPrimitive source : primitives) {
            GltfPrimitive owner = source.geometryOwner();
            GltfPrimitive draw = owners.get(owner);
            if (draw == null) {
                GltfMaterial material = owner.material();
                var mapping = mappings.get(owner);
                if (mapping != null && variant >= 0) material = mapping.getOrDefault(variant, material);
                GltfMaterial effective = resolved.computeIfAbsent(material, m -> apply(m, appearance));
                draw = effective.equals(owner.material()) ? owner : owner.withMaterial(effective, null);
                owners.put(owner, draw);
                blended |= effective.alphaMode() == GltfMaterial.AlphaMode.BLEND;
                transmissive |= effective.transmissive();
            }
            if (draw == owner) selected.add(source);
            else if (source == owner) selected.add(draw);
            else selected.add(source.withMaterial(draw.material(), draw));
        }
        Selection result = new Selection(List.copyOf(selected), blended, transmissive);
        if (cache.size() >= 32) cache.remove(cache.keySet().iterator().next());
        cache.put(appearance, result);
        return result;
    }

    private GltfMaterial apply(GltfMaterial material, GltfAppearance appearance) {
        Integer index = indices.get(material);
        GltfMaterial result = appearance.global().apply(material);
        if (index == null) return result;
        GltfMaterialOverride override = appearance.indexed().get(index);
        if (override == null) override = appearance.named().get(names.get(index));
        return override == null ? result : override.apply(result);
    }

    void clear() {
        cache.clear();
    }
}
