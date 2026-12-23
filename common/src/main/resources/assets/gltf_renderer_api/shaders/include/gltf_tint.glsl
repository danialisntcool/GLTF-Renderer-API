vec3 copyTint(float packedTint) {
    int value = int(packedTint) - 1;
    if (value < 0) return vec3(1.0);
    vec3 root = vec3(value >> 16 & 255, value >> 8 & 255, value & 255) / 255.0;
    return root * root;
}

