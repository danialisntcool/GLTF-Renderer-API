package me.danialisntcool.gltfapi.client.gltf;

import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** One catalog per resource reload. Image equality includes the full encoded bytes. */
final class GltfTextureCatalog {
    record Entry(ResourceLocation location, GltfEmbeddedTexture texture) {}

    record Source(GltfImageData image, GltfSampler sampler, boolean color) {}

    private final Map<GltfEmbeddedTexture, Entry> entries = new HashMap<>();
    private final Map<Source, ResourceLocation> existing;
    private final Set<ResourceLocation> occupied;
    private final Set<ResourceLocation> taken = new HashSet<>();
    private final Set<ResourceLocation> reused = new HashSet<>();

    GltfTextureCatalog() {
        this(Map.of(), Set.of());
    }

    // A single-model reload keeps unchanged textures and never replaces one that another model uses.
    GltfTextureCatalog(Map<Source, ResourceLocation> existing, Set<ResourceLocation> occupied) {
        this.existing = existing;
        this.occupied = occupied;
    }

    synchronized Entry intern(ResourceLocation proposed, GltfEmbeddedTexture source) {
        return entries.computeIfAbsent(source, key -> new Entry(choose(proposed, key), key));
    }

    Set<ResourceLocation> reused() {
        return reused;
    }

    private ResourceLocation choose(ResourceLocation proposed, GltfEmbeddedTexture texture) {
        ResourceLocation same = existing.get(new Source(texture.primary(), texture.sampler(), texture.color()));
        if (same != null && taken.add(same)) {
            reused.add(same);
            return same;
        }
        ResourceLocation free = proposed;
        for (int copy = 1; occupied.contains(free) || !taken.add(free); copy++) free = proposed.withSuffix("/" + copy);
        return free;
    }
}