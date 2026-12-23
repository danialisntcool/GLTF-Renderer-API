package me.danialisntcool.gltfapi.client.gltf;

record GltfEmbeddedTexture(GltfImageData primary, GltfImageData fallback, GltfSampler sampler, boolean color) {
}
