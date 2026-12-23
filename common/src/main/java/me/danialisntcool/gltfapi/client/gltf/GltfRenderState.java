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
    private Map<GltfPrimitive, GltfDeformedGeometry> deformedGeometry;
    private Map<GltfPrimitive, float[]> primitiveBounds;
    final Object poseId = new Object();
    long frame;
    GltfBounds bounds;
    private float[] box;
    boolean loose;
    byte joined;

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

    float[] box(GltfModel model) {
        if (box == null) {
            var min = model.bounds(this).minimum();
            var max = model.bounds(this).maximum();
            box = new float[]{min.x, min.y, min.z, max.x, max.y, max.z};
        }
        return box;
    }

    float[] primitiveBounds(GltfModel model, GltfPrimitive primitive) {
        if (!primitive.deforms()) return primitive.restBounds();
        GltfPrimitive source = primitive.poseSource();
        if (primitiveBounds == null) primitiveBounds = new IdentityHashMap<>();
        float[] box = primitiveBounds.get(source);
        if (box == null) {
            box = GltfPosedBounds.local(model, this, source);
            primitiveBounds.put(source, box);
        }
        return box;
    }

    GltfDeformedGeometry cachedDeformedGeometry(GltfPrimitive primitive) {
        return deformedGeometry == null ? null : deformedGeometry.get(primitive);
    }

    void cacheDeformedGeometry(GltfPrimitive primitive, GltfDeformedGeometry geometry) {
        if (deformedGeometry == null) deformedGeometry = new IdentityHashMap<>();
        deformedGeometry.put(primitive, geometry);
    }
}
