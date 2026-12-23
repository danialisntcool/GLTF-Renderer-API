float gltf_fog_distance(vec3 position, int shape) {
    return shape == 0 ? length(position) : max(length(position.xz), abs(position.y));
}
