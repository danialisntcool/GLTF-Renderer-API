package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.api.client.GltfBounds;
import org.joml.Matrix4f;
import org.joml.Vector3f;

final class GltfPosedBounds {
    static GltfBounds calculate(GltfModel model, GltfRenderState state) {
        Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
        Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
        Matrix4f transform = new Matrix4f();
        Matrix4f joint = new Matrix4f();
        Vector3f transformedMin = new Vector3f();
        Vector3f transformedMax = new Vector3f();
        for (GltfPrimitive primitive : model.primitives()) {
            if (!state.visibleNodes().get(primitive.nodeIndex())) continue;
            GltfBounds local = primitive.morphedBounds(state.morphWeights()[primitive.nodeIndex()]);
            Vector3f localMin = local.minimum();
            Vector3f localMax = local.maximum();
            float[] matrices = primitive.skinIndex() < 0 ? null : model.skinMatrices(primitive, state);
            for (Matrix4f instance : primitive.instances()) {
                transform.set(state.transforms()[primitive.nodeIndex()]).mul(instance);
                if (matrices == null || primitive.activeJoints().isEmpty()) {
                    transform.transformAab(localMin, localMax, transformedMin, transformedMax);
                    min.min(transformedMin);
                    max.max(transformedMax);
                } else {
                    for (int index = primitive.activeJoints().nextSetBit(0); index >= 0;
                         index = primitive.activeJoints().nextSetBit(index + 1)) {
                        joint.set(matrices, index * 16);
                        transform.mul(joint, joint).transformAab(localMin, localMax, transformedMin, transformedMax);
                        min.min(transformedMin);
                        max.max(transformedMax);
                    }
                }
            }
        }
        if (!Float.isFinite(min.x)) {
            min.zero();
            max.zero();
        }
        return new GltfBounds(min, max).inflated(0.001F);
    }

}
