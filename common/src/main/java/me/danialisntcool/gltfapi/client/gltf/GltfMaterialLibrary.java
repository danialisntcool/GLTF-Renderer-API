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
    private static final int KEPT_LOOKS = 32;
    private static final int MAX_LOOKS = 512;

    static final class Selection {
        private final List<GltfPrimitive> primitives;
        private final boolean blended, transmissive, seeThroughParts;
        private long frame;

        private Selection(List<GltfPrimitive> primitives, boolean blended, boolean transmissive, boolean seeThroughParts) {
            this.primitives = primitives;
            this.blended = blended;
            this.transmissive = transmissive;
            this.seeThroughParts = seeThroughParts;
        }

        List<GltfPrimitive> primitives() {
            return primitives;
        }

        boolean blended() {
            return blended;
        }

        boolean transmissive() {
            return transmissive;
        }

        boolean seeThroughParts() {
            return seeThroughParts;
        }
    }

    private final List<String> names;
    private final List<String> variants;
    private final Map<GltfMaterial, Integer> indices = new IdentityHashMap<>();
    private final Map<Integer, GltfMaterial> available;
    private final Map<GltfPrimitive, Map<Integer, GltfMaterial>> mappings;
    private record Look(GltfAppearance appearance, boolean joined) {}

    private final Map<Look, Selection> cache = new LinkedHashMap<>(16, 0.75f, true);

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

    Map<Integer, GltfMaterial> variantsOf(GltfPrimitive primitive) {
        return mappings.get(primitive.variantOwner());
    }

    Optional<GltfMaterial> material(int index) {
        return Optional.ofNullable(available.get(index));
    }

    Selection select(GltfModel model, List<GltfPrimitive> primitives, GltfAppearance appearance) {
        return select(model, primitives, appearance, false);
    }

    Selection select(GltfModel model, List<GltfPrimitive> primitives, GltfAppearance appearance, boolean joined) {
        long frame = GltfFrame.index();
        int kind = joined ? 1 : 0;
        if (appearance == lastLooks[kind]) {
            lastSelections[kind].frame = frame;
            return lastSelections[kind];
        }
        Look look = new Look(appearance, joined);
        Selection found = cache.get(look);
        if (found == null) {
            found = build(model, primitives, appearance);
            var oldest = cache.values().iterator();
            while (cache.size() >= KEPT_LOOKS && (oldest.next().frame < frame - 1 || cache.size() >= MAX_LOOKS)) oldest.remove();
            cache.put(look, found);
        }
        found.frame = frame;
        lastLooks[kind] = appearance;
        lastSelections[kind] = found;
        return found;
    }

    private Selection build(GltfModel model, List<GltfPrimitive> primitives, GltfAppearance appearance) {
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
        boolean seeThroughParts = false;
        for (GltfPrimitive source : primitives) {
            GltfPrimitive owner = source.geometryOwner();
            GltfPrimitive draw = owners.get(owner);
            if (draw == null) {
                GltfMaterial material = owner.material();
                var mapping = variantsOf(owner);
                if (mapping != null && variant >= 0) material = mapping.getOrDefault(variant, material);
                GltfMaterial effective = resolved.computeIfAbsent(material, m -> apply(m, appearance));
                draw = effective.equals(owner.material()) ? owner : owner.withMaterial(effective, null);
                owners.put(owner, draw);
                blended |= effective.alphaMode() == GltfMaterial.AlphaMode.BLEND;
                transmissive |= effective.transmissive();
                seeThroughParts |= owner.joined() && (effective.transmissive() || effective.alphaMode() == GltfMaterial.AlphaMode.BLEND);
            }
            if (draw == owner) selected.add(source);
            else if (source == owner) selected.add(draw);
            else selected.add(source.withMaterial(draw.material(), draw));
        }
        return new Selection(List.copyOf(selected), blended, transmissive, seeThroughParts);
    }

    private GltfMaterial apply(GltfMaterial material, GltfAppearance appearance) {
        Integer index = indices.get(material);
        GltfMaterial result = appearance.global().apply(material);
        if (index == null) return result;
        GltfMaterialOverride override = appearance.indexed().get(index);
        if (override == null) override = appearance.named().get(names.get(index));
        return override == null ? result : override.apply(result);
    }

    record Tinted(GltfAppearance untinted, int tint) {}

    private final GltfAppearance[] lastLooks = new GltfAppearance[2];
    private final Selection[] lastSelections = new Selection[2];
    private GltfAppearance lastTintedLook;
    private Tinted lastTinted;
    private final Map<GltfAppearance, Tinted> tints = new LinkedHashMap<>(16, 0.75f, true);

    Tinted separateTint(GltfAppearance appearance) {
        if (appearance == lastTintedLook) return lastTinted;
        Tinted found = tints.get(appearance);
        if (found == null) {
            found = split(appearance);
            if (tints.size() >= 1024) tints.remove(tints.keySet().iterator().next());
            tints.put(appearance, found);
        }
        lastTintedLook = appearance;
        return lastTinted = found;
    }

    private static Tinted split(GltfAppearance appearance) {
        var global = appearance.global();
        var tint = global.tint();
        boolean plain = tint != null && tint.alpha() == 1 && global.replacement() == null
                && appearance.named().values().stream().allMatch(override -> override.replacement() == null)
                && appearance.indexed().values().stream().allMatch(override -> override.replacement() == null);
        if (!plain) return new Tinted(appearance, 0);
        var rest = new GltfAppearance(appearance.variantName(), appearance.variantIndex(),
                new GltfMaterialOverride(null, global.textures(), null, global.emissive(), global.extensions()), appearance.named(), appearance.indexed());
        return new Tinted(rest.equals(GltfAppearance.DEFAULT) ? GltfAppearance.DEFAULT : rest,
                1 + (packed(tint.red()) << 16 | packed(tint.green()) << 8 | packed(tint.blue())));
    }

    private static int packed(float value) {
        return Math.round((float) Math.sqrt(value) * 255);
    }

    void clear() {
        cache.clear();
        tints.clear();
        java.util.Arrays.fill(lastLooks, null);
        java.util.Arrays.fill(lastSelections, null);
        lastTintedLook = null;
        lastTinted = null;
    }
}
