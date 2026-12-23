#version 150

#moj_import <gltf_renderer_api:gltf_fog.glsl>

in vec3 Position;
in vec2 UV0;
in vec2 UV1;
in vec4 Color;
in vec3 Normal;
in vec4 Joints;
in vec4 Weights;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform mat3 NormalMat;
uniform mat3 IViewRotMat;
uniform int FogShape;
uniform ivec2 LightUV;
uniform int HasInstances;
uniform int PoseBase;
uniform int InstanceBase;
#moj_import <gltf_renderer_api:gltf_pose.glsl>
#moj_import <gltf_renderer_api:gltf_tint.glsl>

out float vertexDistance;
out vec4 vertexColor;
out vec4 lightMapColor;
out vec2 primaryTextureCoordinates;
out vec2 secondaryTextureCoordinates;
out vec3 viewPosition;
out vec3 viewNormal;

uniform sampler2D Sampler2;
uniform sampler2D Sampler6;
uniform ivec2 OverlayUV;

out vec4 overlayColor;

void main() {
    vec3 skinnedPosition = Position;
    vec3 skinnedNormal = Normal;
    int poseOffset = 0;
    float tint = 0.0;
    mat4 drawMatrix = ModelViewMat;
    mat3 normalMatrix = NormalMat;
    ivec2 lightUv = LightUV;
    ivec2 overlayUv = OverlayUV;
    if (HasInstances == 1) {
        int first = InstanceBase + gl_InstanceID * 8;
        mat4 instanceMatrix = mat4(texelFetch(Sampler8, first), texelFetch(Sampler8, first + 1),
                texelFetch(Sampler8, first + 2), texelFetch(Sampler8, first + 3));
        vec4 normalColumn = texelFetch(Sampler8, first + 4);
        poseOffset = PoseBase + int(normalColumn.w);
        vec4 lastColumn = texelFetch(Sampler8, first + 6);
        normalMatrix = mat3(ModelViewMat) * mat3(normalColumn.xyz,
                texelFetch(Sampler8, first + 5).xyz, lastColumn.xyz);
        tint = lastColumn.w;
        drawMatrix = ModelViewMat * instanceMatrix;
        ivec4 instanceLighting = ivec4(texelFetch(Sampler8, first + 7));
        lightUv = instanceLighting.xy;
        overlayUv = instanceLighting.zw;
    }
    deform(gl_VertexID, poseOffset, Joints, Weights, skinnedPosition, skinnedNormal);
    vec4 position = drawMatrix * vec4(skinnedPosition, 1.0);
    gl_Position = ProjMat * position;
    vertexDistance = gltf_fog_distance(IViewRotMat * position.xyz, FogShape);
    vertexColor = vec4(Color.rgb * copyTint(tint), Color.a);
    lightMapColor = texelFetch(Sampler2, clamp(lightUv / 16, ivec2(0), ivec2(15)), 0);
    overlayColor = texelFetch(Sampler6, clamp(overlayUv, ivec2(0), ivec2(15)), 0);
    primaryTextureCoordinates = UV0;
    secondaryTextureCoordinates = UV1;
    viewPosition = position.xyz;
    viewNormal = normalize(normalMatrix * skinnedNormal);
}
