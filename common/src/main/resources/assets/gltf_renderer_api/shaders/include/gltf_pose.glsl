uniform samplerBuffer Sampler8;
uniform sampler2D Sampler9;
uniform int HasSkin;
uniform int MorphCount;
uniform int MorphStride;

vec3 morphDelta(int index) {
    int width = textureSize(Sampler9, 0).x;
    return texelFetch(Sampler9, ivec2(index % width, index / width), 0).xyz;
}

mat4 jointMatrix(int base, int joint) {
    int offset = base + joint * 4;
    return mat4(texelFetch(Sampler8, offset), texelFetch(Sampler8, offset + 1),
                texelFetch(Sampler8, offset + 2), texelFetch(Sampler8, offset + 3));
}

mat4 skinMatrix(int pose, vec4 joints, vec4 influences) {
    int base = pose + (MorphCount + 3) / 4;
    mat4 skin = jointMatrix(base, int(joints.x)) * influences.x;
    if (influences.y != 0.0) skin += jointMatrix(base, int(joints.y)) * influences.y;
    if (influences.z != 0.0) skin += jointMatrix(base, int(joints.z)) * influences.z;
    if (influences.w != 0.0) skin += jointMatrix(base, int(joints.w)) * influences.w;
    return skin;
}

mat3 normalTransform(mat3 linear) {
    mat3 cofactor = mat3(cross(linear[1], linear[2]), cross(linear[2], linear[0]), cross(linear[0], linear[1]));
    return dot(linear[0], cofactor[0]) < 0.0 ? -cofactor : cofactor;
}

void deform(int vertex, int pose, vec4 joints, vec4 influences, inout vec3 position, inout vec3 normal) {
    for (int i = 0; i < MorphCount; ++i) {
        float weight = texelFetch(Sampler8, pose + i / 4)[i % 4];
        if (weight == 0.0) continue;
        int index = (vertex * MorphCount + i) * MorphStride;
        position += morphDelta(index) * weight;
        normal += morphDelta(index + 1) * weight;
    }
    if (HasSkin == 1) {
        mat4 skin = skinMatrix(pose, joints, influences);
        position = (skin * vec4(position, 1.0)).xyz;
        normal = mat3(skin) * normal;
    } else if (HasSkin == 2) {
        mat4 part = jointMatrix(pose, int(joints.x));
        position = (part * vec4(position, 1.0)).xyz;
        normal = normalTransform(mat3(part)) * normal;
    }
}

void deform(int vertex, int pose, vec4 joints, vec4 influences, inout vec3 position, inout vec3 normal,
            inout vec4 tangent) {
    for (int i = 0; i < MorphCount; ++i) {
        float weight = texelFetch(Sampler8, pose + i / 4)[i % 4];
        if (weight == 0.0) continue;
        int index = (vertex * MorphCount + i) * MorphStride;
        position += morphDelta(index) * weight;
        normal += morphDelta(index + 1) * weight;
        if (MorphStride > 2) tangent.xyz += morphDelta(index + 2) * weight;
    }
    if (HasSkin != 0) {
        mat4 skin = HasSkin == 1 ? skinMatrix(pose, joints, influences) : jointMatrix(pose, int(joints.x));
        mat3 linear = mat3(skin);
        position = (skin * vec4(position, 1.0)).xyz;
        normal = (HasSkin == 1 ? linear : normalTransform(linear)) * normal;
        tangent.xyz = linear * tangent.xyz;
        if (determinant(linear) < 0.0) tangent.w = -tangent.w;
    }
}
