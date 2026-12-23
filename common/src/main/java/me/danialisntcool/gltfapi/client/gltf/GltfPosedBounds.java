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
        Vector3f low = new Vector3f(), high = new Vector3f(), localMin = new Vector3f(), localMax = new Vector3f();
        for (GltfPrimitive primitive : model.boundedParts(state)) {
            if (!model.visible(primitive, state)) continue;
            float[] weights = state.morphWeights()[primitive.nodeIndex()];
            float[] matrices = primitive.skinIndex() < 0 || primitive.activeJoints().isEmpty() ? null : model.skinMatrices(primitive, state);
            if (matrices == null) {
                GltfBounds local = primitive.morphedBounds(weights);
                localMin.set(local.minimum());
                localMax.set(local.maximum());
            } else {
                primitive.morphOffsets(weights, low, high);
            }
            for (Matrix4f instance : primitive.instances()) {
                transform.set(GltfModel.place(primitive, state)).mul(instance);
                if (matrices == null) {
                    transform.transformAab(localMin, localMax, transformedMin, transformedMax);
                    min.min(transformedMin);
                    max.max(transformedMax);
                } else {
                    for (int index = primitive.activeJoints().nextSetBit(0); index >= 0;
                         index = primitive.activeJoints().nextSetBit(index + 1)) {
                        if (hidden(matrices, index)) continue;
                        primitive.jointBox(index, localMin, localMax);
                        joint.set(matrices, index * 16);
                        transform.mul(joint, joint).transformAab(localMin.add(low), localMax.add(high), transformedMin, transformedMax);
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

    private static boolean hidden(float[] matrices, int joint) {
        return matrices[joint * 16 + 15] == 0;
    }

    static float[] local(GltfModel model, GltfRenderState state, GltfPrimitive primitive) {
        float[] weights = state.morphWeights()[primitive.nodeIndex()];
        Vector3f min = new Vector3f(Float.POSITIVE_INFINITY), max = new Vector3f(Float.NEGATIVE_INFINITY);
        if (primitive.skinIndex() >= 0 && !primitive.activeJoints().isEmpty()) {
            float[] matrices = model.skinMatrices(primitive, state);
            Matrix4f joint = new Matrix4f();
            Vector3f low = new Vector3f(), high = new Vector3f(), boxMin = new Vector3f(), boxMax = new Vector3f();
            Vector3f morphLow = new Vector3f(), morphHigh = new Vector3f();
            primitive.morphOffsets(weights, morphLow, morphHigh);
            for (int index = primitive.activeJoints().nextSetBit(0); index >= 0; index = primitive.activeJoints().nextSetBit(index + 1)) {
                if (hidden(matrices, index)) continue;
                primitive.jointBox(index, boxMin, boxMax);
                joint.set(matrices, index * 16).transformAab(boxMin.add(morphLow), boxMax.add(morphHigh), low, high);
                min.min(low);
                max.max(high);
            }
        } else {
            GltfBounds morphed = primitive.morphedBounds(weights);
            min = morphed.minimum();
            max = morphed.maximum();
        }
        return new float[]{min.x, min.y, min.z, max.x, max.y, max.z};
    }
}
