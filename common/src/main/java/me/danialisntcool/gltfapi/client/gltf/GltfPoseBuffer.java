package me.danialisntcool.gltfapi.client.gltf;

import it.unimi.dsi.fastutil.floats.FloatArrayList;

final class GltfPoseBuffer {
    private static final FloatArrayList SINGLE = new FloatArrayList();

    private GltfPoseBuffer() {}

    static int size(GltfModel model, GltfRenderState state, GltfPrimitive primitive) {
        int weights = (primitive.morphTargetCount() + 3) & ~3;
        return weights + (primitive.skinIndex() < 0 ? 0 : model.skinMatrices(primitive, state).length);
    }

    static int append(FloatArrayList target, GltfModel model, GltfRenderState state, GltfPrimitive primitive) {
        int texel = target.size() / 4;
        int count = primitive.morphTargetCount();
        if (count > 0) {
            target.addElements(target.size(), state.morphWeights()[primitive.nodeIndex()], 0, count);
            while ((target.size() & 3) != 0) target.add(0);
        }
        if (primitive.skinIndex() >= 0) target.addElements(target.size(), model.skinMatrices(primitive, state));
        return texel;
    }

    static int upload(GltfModel model, GltfRenderState state, GltfPrimitive primitive) {
        if (!primitive.deforms()) return 0;
        SINGLE.clear();
        append(SINGLE, model, state, primitive);
        return GltfInstanceBuffer.upload(SINGLE.elements(), SINGLE.size());
    }
}
