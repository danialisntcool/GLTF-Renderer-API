package me.danialisntcool.gltfapi.client.gltf;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import me.danialisntcool.gltfapi.api.client.GltfBounds;
import org.joml.Matrix4f;

import java.util.BitSet;
import java.util.IdentityHashMap;
import java.util.Map;

final class GltfRenderState {
    private final Matrix4f[] transforms;
    private final BitSet visibleNodes;
    private final float[][] morphWeights;
    private Long2ObjectOpenHashMap<float[]> skinMatrices;
    private final Map<GltfPrimitive, GltfDeformedGeometry> deformedGeometry = new IdentityHashMap<>();
    GltfBounds bounds;

    GltfRenderState(Matrix4f[] transforms, BitSet visibleNodes, float[][] morphWeights) {
        this.transforms = transforms;
        this.visibleNodes = visibleNodes;
        this.morphWeights = morphWeights;
    }

    Matrix4f[] transforms() {
        return transforms;
    }

    BitSet visibleNodes() {
        return visibleNodes;
    }

    float[][] morphWeights() {
        return morphWeights;
    }

    float[] cachedSkinMatrices(long nodeAndSkin) {
        return skinMatrices == null ? null : skinMatrices.get(nodeAndSkin);
    }

    void cacheSkinMatrices(long nodeAndSkin, float[] matrices) {
        if (skinMatrices == null) {
            skinMatrices = new Long2ObjectOpenHashMap<>();
        }
        skinMatrices.put(nodeAndSkin, matrices);
    }

    GltfDeformedGeometry cachedDeformedGeometry(GltfPrimitive primitive) {
        return deformedGeometry.get(primitive);
    }

    void cacheDeformedGeometry(GltfPrimitive primitive, GltfDeformedGeometry geometry) {
        deformedGeometry.put(primitive, geometry);
    }
}
