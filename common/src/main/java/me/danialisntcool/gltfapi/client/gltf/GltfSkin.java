package me.danialisntcool.gltfapi.client.gltf;

import org.joml.Matrix4f;

import java.util.Arrays;
import java.util.List;

record GltfSkin(String name, int[] joints, List<Matrix4f> inverseBindMatrices, int root) {
    static final int MAX_JOINTS = 256;

    GltfSkin(String name, int[] joints, List<Matrix4f> inverseBindMatrices) {
        this(name, joints, inverseBindMatrices, -1);
    }

    GltfSkin {
        joints = Arrays.copyOf(joints, joints.length);
        inverseBindMatrices = inverseBindMatrices.stream().map(matrix -> new Matrix4f(matrix).determineProperties()).toList();
    }
}
