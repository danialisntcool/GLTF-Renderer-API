package me.danialisntcool.gltfapi.client.gltf;

import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;

import java.util.Arrays;
import java.util.List;

record GltfNode(
        String name,
        int parent,
        int[] children,
        int mesh,
        int skin,
        Matrix4f matrix,
        Vector3f translation,
        Quaternionf rotation,
        Vector3f scale,
        float[] weights
) {
    GltfNode {
        children = Arrays.copyOf(children, children.length);
        matrix = matrix == null ? null : new Matrix4f(matrix);
        translation = new Vector3f(translation);
        rotation = new Quaternionf(rotation);
        scale = new Vector3f(scale);
        weights = Arrays.copyOf(weights, weights.length);
    }

    Matrix4f localTransform(NodePose pose, Quaternionfc rotationOffset) {
        if (matrix != null) {
            Matrix4f result = new Matrix4f(matrix);
            return rotationOffset == null ? result : result.rotate(rotationOffset);
        }
        Vector3f offset = pose == null ? translation : pose.translation(), size = pose == null ? scale : pose.scale();
        Quaternionf turn = pose == null ? rotation : pose.rotation();
        if (rotationOffset == null) return new Matrix4f().translationRotateScale(offset, turn, size);
        return new Matrix4f().translationRotate(offset, turn).rotate(rotationOffset).scale(size);
    }

    NodePose pose() {
        return new NodePose(new Vector3f(translation), new Quaternionf(rotation), new Vector3f(scale),
                Arrays.copyOf(weights, weights.length));
    }

    void rest(NodePose pose) {
        pose.translation().set(translation);
        pose.rotation().set(rotation);
        pose.scale().set(scale);
        System.arraycopy(weights, 0, pose.weights(), 0, weights.length);
    }

    static int commonAncestor(List<GltfNode> nodes, int[] selected) {
        if (selected.length == 1) return selected[0];
        java.util.BitSet shared = null;
        for (int node : selected) {
            java.util.BitSet path = new java.util.BitSet(nodes.size());
            for (int current = node; current >= 0; current = nodes.get(current).parent()) path.set(current);
            if (shared == null) shared = path; else shared.and(path);
        }
        if (shared == null || shared.isEmpty()) return -1;
        int current = selected[0];
        while (!shared.get(current)) current = nodes.get(current).parent();
        return current;
    }

    static int[] parentFirstOrder(List<GltfNode> nodes) {
        int[] order = new int[nodes.size()];
        int count = 0;
        for (int index = 0; index < nodes.size(); index++) {
            if (nodes.get(index).parent() < 0) {
                order[count++] = index;
            }
        }
        for (int index = 0; index < count; index++) {
            for (int child : nodes.get(order[index]).children()) {
                order[count++] = child;
            }
        }
        if (count != nodes.size()) {
            throw new GltfLoadException("glTF node hierarchy contains a cycle");
        }
        return order;
    }

    record NodePose(Vector3f translation, Quaternionf rotation, Vector3f scale, float[] weights) {
    }
}
