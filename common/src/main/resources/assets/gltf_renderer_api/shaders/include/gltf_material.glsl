uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform sampler2D Sampler3;
uniform sampler2D Sampler4;
uniform sampler2D Sampler5;
uniform sampler2D Sampler7;
uniform vec4 ColorModulator;
uniform vec4 BaseColorFactor;
uniform int AlphaMode;
uniform float EnvironmentStrength;
uniform mat3 IViewRotMat;
uniform vec3 Light0_Direction;
uniform vec3 Light1_Direction;
uniform float AlphaCutoff;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;
uniform int HasBaseColorTexture;
uniform int HasMetallicRoughnessTexture;
uniform int HasNormalTexture;
uniform int OcclusionSource;
uniform int HasEmissiveTexture;
uniform int BaseColorDecodedSrgb;
uniform int EmissiveDecodedSrgb;
uniform int IsUnlit;
uniform int GuiMode;
uniform float MetallicFactor;
uniform float RoughnessFactor;
uniform float NormalScale;
uniform float OcclusionStrength;
uniform vec3 EmissiveFactor;
uniform ivec4 TextureCoordinateSets;
uniform int EmissiveTextureCoordinateSet;
uniform vec4 BaseColorUvTransform;
uniform vec4 MetallicRoughnessUvTransform;
uniform vec4 NormalUvTransform;
uniform vec4 OcclusionUvTransform;
uniform vec4 EmissiveUvTransform;
uniform float BaseColorUvRotation;
uniform float MetallicRoughnessUvRotation;
uniform float NormalUvRotation;
uniform float OcclusionUvRotation;
uniform float EmissiveUvRotation;

in float vertexDistance;
in vec4 vertexColor;
in vec4 lightMapColor;
in vec4 overlayColor;
in vec2 primaryTextureCoordinates;
in vec2 secondaryTextureCoordinates;
in vec3 viewPosition;
in vec3 viewNormal;
#ifdef GLTF_EXTENDED
in vec4 additionalTextureCoordinates;
in vec4 viewTangent;
#endif

vec3 safeNormal(vec3 value) {
    float squaredLength = dot(value, value);
    return squaredLength > 0.00000001 ? value * inversesqrt(squaredLength) : vec3(0.0, 0.0, 1.0);
}

vec3 toLinear(vec3 value) {
    return mix(value / 12.92, pow((value + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), value));
}

vec3 toSrgb(vec3 value) {
    value = max(value, vec3(0.0));
    return mix(value * 12.92, 1.055 * pow(value, vec3(1.0 / 2.4)) - 0.055,
            step(vec3(0.0031308), value));
}

// Smaller mips average leaves and hair with the gaps between them, which lowers their alpha.
float distantAlpha(float alpha, vec2 uv) {
    vec2 size = vec2(textureSize(Sampler0, 0));
    vec2 dx = dFdx(uv) * size;
    vec2 dy = dFdy(uv) * size;
    return alpha * (1.0 + max(0.0, 0.125 * log2(max(max(dot(dx, dx), dot(dy, dy)), 1.0))));
}

vec3 withOverlay(vec3 color, vec3 light, float alpha) {
    return mix(overlayColor.rgb * light * alpha, color, overlayColor.a);
}

float distributionGgx(float nDotH, float alphaSquared) {
    float denominator = nDotH * nDotH * (alphaSquared - 1.0) + 1.0;
    return alphaSquared / max(3.14159265 * denominator * denominator, 0.0000001);
}

float visibilityGgx(float nDotL, float nDotV, float alphaSquared) {
    return 0.5 / max(nDotL * sqrt(nDotV * nDotV * (1.0 - alphaSquared) + alphaSquared)
            + nDotV * sqrt(nDotL * nDotL * (1.0 - alphaSquared) + alphaSquared), 0.0001);
}

vec3 environmentRadiance(vec3 direction, float roughness) {
    vec3 world = safeNormal(GuiMode == 1 ? direction : IViewRotMat * direction);
    vec2 environmentUv = vec2(atan(world.z, world.x) / 6.28318531 + 0.5,
            acos(clamp(world.y, -1.0, 1.0)) / 3.14159265);
    return toLinear(textureLod(Sampler7, environmentUv, roughness * 7.0).rgb);
}

vec2 environmentResponse(float nDotV, float roughness) {
    vec4 coefficients = roughness * vec4(-1.0, -0.0275, -0.572, 0.022)
            + vec4(1.0, 0.0425, 1.04, -0.04);
    float a004 = min(coefficients.x * coefficients.x, exp2(-9.28 * nDotV))
            * coefficients.x + coefficients.y;
    return vec2(-1.04, 1.04) * a004 + coefficients.zw;
}

vec2 textureCoordinates(int coordinateSet) {
#ifdef GLTF_EXTENDED
    if (coordinateSet > 1) return coordinateSet == 2 ? additionalTextureCoordinates.xy : additionalTextureCoordinates.zw;
#endif
    return coordinateSet == 1 ? secondaryTextureCoordinates : primaryTextureCoordinates;
}

vec2 transformedUv(int coordinateSet, vec4 transform, float rotation) {
    vec2 scaled = textureCoordinates(coordinateSet) * transform.zw;
    float sine = sin(rotation);
    float cosine = cos(rotation);
    return vec2(cosine * scaled.x + sine * scaled.y, cosine * scaled.y - sine * scaled.x) + transform.xy;
}

vec3 derivedNormal(vec3 sampled, vec2 uv) {
    vec3 positionDx = dFdx(viewPosition);
    vec3 positionDy = dFdy(viewPosition);
    vec2 uvDx = dFdx(uv);
    vec2 uvDy = dFdy(uv);
    float uvMagnitude = max(dot(uvDx, uvDx), dot(uvDy, uvDy));
    float positionMagnitude = max(dot(positionDx, positionDx), dot(positionDy, positionDy));
    if (uvMagnitude < 1e-30 || positionMagnitude < 1e-30) return safeNormal(viewNormal);
    uvDx *= inversesqrt(uvMagnitude);
    uvDy *= inversesqrt(uvMagnitude);
    positionDx *= inversesqrt(positionMagnitude);
    positionDy *= inversesqrt(positionMagnitude);
    float determinant = uvDx.x * uvDy.y - uvDx.y * uvDy.x;
    if (determinant * determinant < 1e-12 * dot(uvDx, uvDx) * dot(uvDy, uvDy)) {
        return safeNormal(viewNormal);
    }
    vec3 baseNormal = safeNormal(viewNormal);
    vec3 tangent = (positionDx * uvDy.y - positionDy * uvDx.y) * sign(determinant);
    tangent -= baseNormal * dot(baseNormal, tangent);
    if (dot(tangent, tangent) < 1e-20) return baseNormal;
    tangent = safeNormal(tangent);
    // Green points up the image while V grows downward.
    vec3 up = (positionDx * uvDy.x - positionDy * uvDx.x) * sign(determinant);
    vec3 perpendicular = cross(baseNormal, tangent);
    vec3 bitangent = safeNormal(perpendicular) * (dot(perpendicular, up) < 0.0 ? -1.0 : 1.0);
    return safeNormal(mat3(tangent, bitangent, baseNormal) * sampled);
}

#ifdef GLTF_EXTENDED
vec3 mappedNormal(vec3 sampled, vec2 uv, bool authored) {
    if (authored && viewTangent.w != 0.0) {
        vec3 normal = safeNormal(viewNormal);
        vec3 tangent = viewTangent.xyz - normal * dot(normal, viewTangent.xyz);
        if (dot(tangent, tangent) < 1e-20) {
            tangent = abs(normal.x) < 0.9 ? vec3(1.0, 0.0, 0.0) : vec3(0.0, 1.0, 0.0);
            tangent -= normal * dot(normal, tangent);
        }
        tangent = normalize(tangent);
        vec3 bitangent = cross(normal, tangent) * (viewTangent.w < 0.0 ? -1.0 : 1.0);
        return safeNormal(mat3(tangent, bitangent, normal) * sampled);
    }
    return derivedNormal(sampled, uv);
}
#endif
