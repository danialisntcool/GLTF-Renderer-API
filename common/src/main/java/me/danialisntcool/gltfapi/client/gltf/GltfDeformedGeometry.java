package me.danialisntcool.gltfapi.client.gltf;

record GltfDeformedGeometry(float[] positions, float[] normals, float[] tangents) {
    GltfDeformedGeometry(float[] positions, float[] normals) {
        this(positions, normals, null);
    }
}
