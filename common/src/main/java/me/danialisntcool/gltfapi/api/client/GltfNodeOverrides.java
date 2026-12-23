package me.danialisntcool.gltfapi.api.client;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Immutable per-instance edits. Indexed entries take precedence over named entries. */
public record GltfNodeOverrides(Map<String, Edit> named, Map<Integer, Edit> indexed) {
    public static final GltfNodeOverrides NONE = new GltfNodeOverrides(Map.of(), Map.of());

    public enum Visibility { VISIBLE, HIDDEN, HIDDEN_TREE }

    public record Edit(float x, float y, float z, float sx, float sy, float sz, Visibility visibility) {
        public static final Edit DEFAULT = new Edit(0, 0, 0, 1, 1, 1, Visibility.VISIBLE);

        public Edit {
            Objects.requireNonNull(visibility);
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)
                    || !Float.isFinite(sx) || !Float.isFinite(sy) || !Float.isFinite(sz)
                    || sx == 0 || sy == 0 || sz == 0) {
                throw new IllegalArgumentException("Expected finite node offsets and nonzero scale factors");
            }
        }

        /** Adds a parent-space offset to the current animated translation. */
        public Edit translate(float x, float y, float z) {
            return new Edit(x, y, z, sx, sy, sz, visibility);
        }

        /** Multiplies the animated local scale, including the transform inherited by children. */
        public Edit scale(float x, float y, float z) {
            return new Edit(this.x, this.y, this.z, x, y, z, visibility);
        }

        public Edit visibility(Visibility value) {
            return new Edit(x, y, z, sx, sy, sz, value);
        }

        public boolean transforms() {
            return x != 0 || y != 0 || z != 0 || sx != 1 || sy != 1 || sz != 1;
        }
    }

    public GltfNodeOverrides {
        named = Map.copyOf(named);
        indexed = Map.copyOf(indexed);
        for (int index : indexed.keySet()) if (index < 0) throw new IllegalArgumentException("Negative node index");
    }

    public boolean isEmpty() {
        return named.isEmpty() && indexed.isEmpty();
    }

    public Edit resolve(int index, String name) {
        Edit selected = indexed.isEmpty() ? null : indexed.get(index);
        return selected != null ? selected : named.get(name);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private final Map<String, Edit> named = new HashMap<>();
        private final Map<Integer, Edit> indexed = new HashMap<>();

        public Builder node(String name, Edit edit) {
            named.put(Objects.requireNonNull(name), Objects.requireNonNull(edit));
            return this;
        }

        public Builder node(int index, Edit edit) {
            if (index < 0) throw new IllegalArgumentException("Negative node index");
            indexed.put(index, Objects.requireNonNull(edit));
            return this;
        }

        public Builder hide(String name) {
            return node(name, named.getOrDefault(name, Edit.DEFAULT).visibility(Visibility.HIDDEN));
        }

        public Builder hideTree(String name) {
            return node(name, named.getOrDefault(name, Edit.DEFAULT).visibility(Visibility.HIDDEN_TREE));
        }

        public Builder show(String name) {
            return node(name, named.getOrDefault(name, Edit.DEFAULT).visibility(Visibility.VISIBLE));
        }

        public Builder translate(String name, float x, float y, float z) {
            return node(name, named.getOrDefault(name, Edit.DEFAULT).translate(x, y, z));
        }

        public Builder scale(String name, float x, float y, float z) {
            return node(name, named.getOrDefault(name, Edit.DEFAULT).scale(x, y, z));
        }

        public GltfNodeOverrides build() {
            return named.isEmpty() && indexed.isEmpty() ? NONE : new GltfNodeOverrides(named, indexed);
        }
    }
}
