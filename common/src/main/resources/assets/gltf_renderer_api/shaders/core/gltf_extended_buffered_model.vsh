#version 150

#moj_import <gltf_renderer_api:gltf_fog.glsl>

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;
in vec2 MaterialUV1;
in vec4 Tangent;
in vec4 AdditionalUv;
in float MaterialScale;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform mat3 IViewRotMat;
uniform int FogShape;
uniform sampler2D Sampler2;
uniform sampler2D Sampler6;

out float vertexDistance;
out vec4 vertexColor;
out vec4 lightMapColor;
out vec4 overlayColor;
out vec2 primaryTextureCoordinates;
out vec2 secondaryTextureCoordinates;
out vec4 additionalTextureCoordinates;
out vec3 viewPosition;
out vec3 viewNormal;
out vec4 viewTangent;
out float thicknessScale;

void main() {
    vec4 position = ModelViewMat * vec4(Position, 1.0);
    mat3 linear = mat3(ModelViewMat);
    gl_Position = ProjMat * position;
    vertexDistance = gltf_fog_distance(IViewRotMat * position.xyz, FogShape);
    vertexColor = Color;
    lightMapColor = texelFetch(Sampler2, clamp(UV2 / 16, ivec2(0), ivec2(15)), 0);
    overlayColor = texelFetch(Sampler6, clamp(UV1, ivec2(0), ivec2(15)), 0);
    primaryTextureCoordinates = UV0;
    secondaryTextureCoordinates = MaterialUV1;
    additionalTextureCoordinates = AdditionalUv;
    viewPosition = position.xyz;
    viewNormal = normalize(linear * Normal);
    float handedness = determinant(linear);
    viewTangent = vec4(linear * Tangent.xyz, handedness < 0.0 ? -Tangent.w : Tangent.w);
    thicknessScale = MaterialScale * pow(abs(handedness), 1.0 / 3.0);
}
