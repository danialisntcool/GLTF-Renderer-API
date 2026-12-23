uniform int gltf_InstanceBase;
uniform int gltf_PoseBase;
in vec4 gltf_Joints;
in vec4 gltf_Weights;
in int gltf_Vertex;
vec3 gltf_Position;
vec3 gltf_Normal;
vec4 gltf_Tangent;
ivec4 gltf_Lighting;
vec3 gltf_Tint;

vec4 gltf_tinted(vec4 color) {
    if (gltf_Tint == vec3(1.0)) return color;
    vec3 linear = mix(pow((color.rgb + 0.055) / 1.055, vec3(2.4)), color.rgb / 12.92, vec3(lessThanEqual(color.rgb, vec3(0.04045)))) * gltf_Tint;
    return vec4(mix(1.055 * pow(linear, vec3(1.0 / 2.4)) - 0.055, linear * 12.92, vec3(lessThanEqual(linear, vec3(0.0031308)))), color.a);
}

void gltf_place(vec3 position, vec3 normal, vec4 tangent) {
    int first = gltf_InstanceBase + gl_InstanceID * 8;
    mat4 place = mat4(texelFetch(gltf_Sampler8, first), texelFetch(gltf_Sampler8, first + 1),
            texelFetch(gltf_Sampler8, first + 2), texelFetch(gltf_Sampler8, first + 3));
    vec4 column = texelFetch(gltf_Sampler8, first + 4);
    vec4 last = texelFetch(gltf_Sampler8, first + 6);
    mat3 turn = mat3(column.xyz, texelFetch(gltf_Sampler8, first + 5).xyz, last.xyz);
    gltf_Tint = gltf_copyTint(last.w);
    gltf_Lighting = ivec4(texelFetch(gltf_Sampler8, first + 7));
    gltf_deform(gltf_Vertex, gltf_PoseBase + int(column.w), gltf_Joints, gltf_Weights, position, normal, tangent);
    gltf_Position = (place * vec4(position, 1.0)).xyz;
    gltf_Normal = turn * normal;
    gltf_Normal /= max(length(gltf_Normal), 1e-20);
    vec3 along = mat3(place) * tangent.xyz;
    gltf_Tangent = vec4(along / max(length(along), 1e-20), determinant(mat3(place)) < 0.0 ? -tangent.w : tangent.w);
}

