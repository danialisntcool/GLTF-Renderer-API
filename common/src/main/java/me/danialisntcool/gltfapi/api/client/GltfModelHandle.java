package me.danialisntcool.gltfapi.api.client;

import me.danialisntcool.gltfapi.client.gltf.GltfMaterial;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

import java.util.Objects;
import java.util.Optional;
import java.util.List;
import java.util.Map;

public final class GltfModelHandle {
    private final ResourceLocation location;

    GltfModelHandle(ResourceLocation location) {
        this.location = Objects.requireNonNull(location);
    }

    public ResourceLocation location() {
        return location;
    }

    public boolean isLoaded() {
        return GltfApi.isLoaded(this);
    }

    public Optional<GltfModelStatistics> statistics() {
        return GltfApi.statistics(this);
    }

    public Optional<String> loadFailure() {
        return GltfApi.loadFailure(this);
    }

    public List<String> animationNames() {
        return GltfApi.animationNames(this);
    }

    public Map<String, GltfAnimationClip> animationClips() {
        return GltfApi.animationClips(this);
    }

    public List<String> nodeNames() {
        return GltfApi.nodeNames(this);
    }

    public Optional<Matrix4f> nodeTransform(String name, GltfRenderOptions options) {
        return GltfApi.nodeTransform(this, name, options);
    }

    public Optional<Matrix4f> nodeTransform(int index, GltfRenderOptions options) {
        return GltfApi.nodeTransform(this, index, options);
    }

    public List<String> materialNames() {
        return GltfApi.materialNames(this);
    }

    public List<String> variantNames() {
        return GltfApi.variantNames(this);
    }

    /** Only materials referenced by a loaded primitive or its variants have prepared textures. */
    public Optional<GltfMaterial> material(int index) {
        return GltfApi.material(this, index);
    }

    public Optional<GltfMaterial> material(String name) {
        return material(materialNames().indexOf(name));
    }

    public List<String> sceneNames() {
        return GltfApi.sceneNames(this);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof GltfModelHandle handle && location.equals(handle.location);
    }

    @Override
    public int hashCode() {
        return location.hashCode();
    }

    @Override
    public String toString() {
        return "GltfModelHandle[" + location + "]";
    }
}
