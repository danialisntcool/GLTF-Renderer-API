package me.danialisntcool.gltfapi.api.client;

import java.util.Set;

/** Selects local animation channels. Names match every node with that name. Empty sets select all nodes. */
public record GltfAnimationMask(Set<String> names, Set<Integer> indices, boolean descendants) {
    public static final GltfAnimationMask ALL = new GltfAnimationMask(Set.of(), Set.of(), false);

    public GltfAnimationMask {
        names = Set.copyOf(names);
        indices = Set.copyOf(indices);
        for (int index : indices) {
            if (index < 0) throw new IllegalArgumentException("Negative node index");
        }
    }

    public static GltfAnimationMask nodes(String... names) {
        if (names.length == 0) throw new IllegalArgumentException("Expected a node name");
        return new GltfAnimationMask(Set.of(names), Set.of(), false);
    }

    public static GltfAnimationMask subtrees(String... roots) {
        if (roots.length == 0) throw new IllegalArgumentException("Expected a subtree root");
        return new GltfAnimationMask(Set.of(roots), Set.of(), true);
    }

    public static GltfAnimationMask indices(Integer... indices) {
        if (indices.length == 0) throw new IllegalArgumentException("Expected a node index");
        return new GltfAnimationMask(Set.of(), Set.of(indices), false);
    }

    public boolean all() {
        return names.isEmpty() && indices.isEmpty();
    }
}
