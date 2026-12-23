#version 150

#moj_import <gltf_renderer_api:gltf_fog.glsl>

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform mat3 IViewRotMat;
uniform int FogShape;
uniform sampler2D Sampler2;
uniform samplerBuffer Sampler8;

out float vertexDistance;
flat out vec3 light;
out vec2 texCoord;

void main() {
    vec4 sphere = texelFetch(Sampler8, gl_InstanceID * 2);
    vec4 data = texelFetch(Sampler8, gl_InstanceID * 2 + 1);
    vec2 corner = vec2(gl_VertexID & 1, gl_VertexID >> 1);
    vec3 toward = normalize(-sphere.xyz);
    vec3 right = normalize(cross(abs(toward.y) > 0.99 ? vec3(0.0, 0.0, -1.0) : vec3(0.0, 1.0, 0.0), toward));
    vec3 up = cross(toward, right);
    vec2 extent = (corner * 2.0 - 1.0) * sphere.w;
    vec4 position = ModelViewMat * vec4(sphere.xyz + right * extent.x + up * extent.y, 1.0);
    gl_Position = ProjMat * position;
    vertexDistance = gltf_fog_distance(IViewRotMat * position.xyz, FogShape);
    light = texelFetch(Sampler2, clamp(ivec2(data.yz) / 16, ivec2(0), ivec2(15)), 0).rgb;
    float tile = data.x;
    texCoord = (vec2(mod(tile, 16.0), floor(tile / 16.0)) + corner) / 16.0;
}
