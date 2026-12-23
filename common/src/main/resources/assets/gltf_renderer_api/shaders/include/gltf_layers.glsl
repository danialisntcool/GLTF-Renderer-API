uniform sampler2D LayerClearcoat;
uniform sampler2D LayerClearcoatRoughness;
uniform sampler2D LayerClearcoatNormal;
uniform sampler2D LayerTransmission;
uniform sampler2D LayerThickness;
uniform sampler2D LayerSheenColor;
uniform sampler2D LayerSheenRoughness;
uniform sampler2D LayerSpecular;
uniform sampler2D LayerSpecularColor;
uniform sampler2D SceneColor;

// Two rows per texture, then the layer factors.
uniform vec4 Layers[23];
uniform int LayerFlags;
uniform int TransmissionMode;
uniform vec4 SceneRegion;
uniform vec4 SceneViewport;
uniform float SceneMaxLod;
uniform float RefractionRatio;
uniform mat4 ProjMat;

const int TRANSMISSION_SCENE = 1;
const int TRANSMISSION_BLENDED = 2;
const int LAYER_CLEARCOAT = 1 << 9;
const int LAYER_SHEEN = 1 << 10;
const int SHEEN_DECODED_SRGB = 1 << 11;
const int SPECULAR_DECODED_SRGB = 1 << 12;
const int PACKED_CLEARCOAT = 1 << 13;
const int PACKED_THICKNESS = 1 << 14;
const int PACKED_SHEEN = 1 << 15;
const int PACKED_SPECULAR = 1 << 16;
const int CLEARCOAT_USES_TANGENT = 1 << 17;

in float thicknessScale;

struct Surface {
    vec3 normal;
    vec3 view;
    vec3 albedo;
    float metallic;
    float roughness;
    float blur;
    vec3 dielectricF0;
    float dielectricF90;
    float transmission;
    float thickness;
    vec3 sheenColor;
    float sheenRoughness;
    float sheenScale;
    vec3 coatNormal;
    float coatRoughness;
    float coatFresnel;
};

bool hasLayer(int flag) {
    return (LayerFlags & flag) != 0;
}

vec2 layerUv(int slot) {
    vec4 matrix = Layers[slot * 2];
    vec4 offset = Layers[slot * 2 + 1];
    vec2 uv = textureCoordinates(int(offset.z));
    return vec2(dot(matrix.xy, uv), dot(matrix.zw, uv)) + offset.xy;
}

float maximum(vec3 value) {
    return max(value.r, max(value.g, value.b));
}

float filteredRoughness(float roughness, vec3 normal) {
    vec3 normalDx = dFdx(normal);
    vec3 normalDy = dFdy(normal);
    float variance = min(0.25, 0.25 * (dot(normalDx, normalDx) + dot(normalDy, normalDy)));
    return sqrt(min(1.0, roughness * roughness + variance));
}

// Curve fit of the Charlie sheen lobe integrated over the hemisphere, RMS error 0.014.
float sheenAlbedo(float nDotX, float roughness) {
    float r = max(roughness, 0.07);
    float inverse = 1.0 / (r + 0.1);
    float a = -0.921 + 2.6648 * r - 1.45797 * r * r - 1.87109 * inverse;
    float b = -0.68489 + 0.06897 * r + 0.19101 * r * r + 0.2101 * inverse;
    float c = -0.14931 + 1.54705 * r - 1.63826 * r * r;
    return clamp(exp(a * nDotX + b + c * nDotX * nDotX), 0.0, 1.0);
}

float sheenCurve(float x, float weight) {
    float a = mix(21.5473, 25.3245, weight);
    float b = mix(3.82987, 3.32435, weight);
    float c = mix(0.19823, 0.16801, weight);
    float d = mix(-1.97760, -1.27393, weight);
    float e = mix(-4.32054, -4.85967, weight);
    return a / (1.0 + b * pow(x, c)) + d * x + e;
}

float sheenShadowing(float x, float weight) {
    return x < 0.5 ? exp(sheenCurve(x, weight))
            : exp(2.0 * sheenCurve(0.5, weight) - sheenCurve(1.0 - x, weight));
}

float sheenBrdf(float nDotL, float nDotV, float nDotH, float roughness) {
    float alpha = max(roughness, 0.07);
    alpha *= alpha;
    float inverse = 1.0 / alpha;
    float distribution = (2.0 + inverse) * pow(max(1.0 - nDotH * nDotH, 0.0), inverse * 0.5) / 6.28318531;
    float weight = (1.0 - alpha) * (1.0 - alpha);
    float visibility = 1.0 / ((1.0 + sheenShadowing(nDotV, weight) + sheenShadowing(nDotL, weight))
            * 4.0 * nDotV * max(nDotL, 0.0001));
    return distribution * clamp(visibility, 0.0, 1.0);
}

void readLayers(inout Surface surface, float facing) {
    vec4 coat = Layers[18];
    vec4 volume = Layers[19];
    vec4 sheen = Layers[21];
    vec4 specular = Layers[22];
    float nDotV = max(dot(surface.normal, surface.view), 0.0001);

    surface.transmission = 0.0;
    surface.thickness = 0.0;
    if (coat.w > 0.0) {
        vec4 texel = hasLayer(1 << 3) ? texture(LayerTransmission, layerUv(3)) : vec4(1.0);
        surface.transmission = coat.w * texel.r * (1.0 - surface.metallic);
        surface.thickness = volume.x * (hasLayer(PACKED_THICKNESS) ? texel.g
                : hasLayer(1 << 4) ? texture(LayerThickness, layerUv(4)).g : 1.0);
    }

    vec4 specularSample = hasLayer(1 << 8) ? texture(LayerSpecularColor, layerUv(8)) : vec4(1.0);
    vec3 specularTint = hasLayer(SPECULAR_DECODED_SRGB) ? specularSample.rgb : toLinear(specularSample.rgb);
    float specularWeight = volume.z * (hasLayer(PACKED_SPECULAR) ? specularSample.a
            : hasLayer(1 << 7) ? texture(LayerSpecular, layerUv(7)).a : 1.0);
    surface.dielectricF0 = min(volume.y * specular.rgb * specularTint, vec3(1.0)) * specularWeight;
    surface.dielectricF90 = specularWeight;

    surface.sheenColor = vec3(0.0);
    surface.sheenRoughness = 1.0;
    surface.sheenScale = 1.0;
    if (hasLayer(LAYER_SHEEN)) {
        vec4 texel = hasLayer(1 << 5) ? texture(LayerSheenColor, layerUv(5)) : vec4(1.0);
        surface.sheenColor = sheen.rgb * (hasLayer(SHEEN_DECODED_SRGB) ? texel.rgb : toLinear(texel.rgb));
        surface.sheenRoughness = sheen.a * (hasLayer(PACKED_SHEEN) ? texel.a
                : hasLayer(1 << 6) ? texture(LayerSheenRoughness, layerUv(6)).a : 1.0);
        surface.sheenScale = 1.0 - maximum(surface.sheenColor) * sheenAlbedo(nDotV, surface.sheenRoughness);
    }

    surface.coatNormal = surface.normal;
    surface.coatRoughness = 0.04;
    surface.coatFresnel = 0.0;
    if (hasLayer(LAYER_CLEARCOAT)) {
        vec4 texel = hasLayer(1 << 0) ? texture(LayerClearcoat, layerUv(0)) : vec4(1.0);
        float roughness = coat.y * (hasLayer(PACKED_CLEARCOAT) ? texel.g
                : hasLayer(1 << 1) ? texture(LayerClearcoatRoughness, layerUv(1)).g : 1.0);
        surface.coatNormal = safeNormal(viewNormal);
        if (hasLayer(1 << 2)) {
            vec2 uv = layerUv(2);
            vec3 sampled = texture(LayerClearcoatNormal, uv).xyz * 2.0 - 1.0;
            sampled.xy *= coat.z;
            surface.coatNormal = mappedNormal(sampled, uv, hasLayer(CLEARCOAT_USES_TANGENT));
        }
        surface.coatNormal *= facing;
        surface.coatRoughness = filteredRoughness(clamp(roughness, 0.04, 1.0), surface.coatNormal);
        float grazing = 1.0 - clamp(abs(dot(surface.coatNormal, surface.view)), 0.0, 1.0);
        surface.coatFresnel = coat.x * texel.r * (0.04 + 0.96 * pow(grazing, 5.0));
    }
}

vec3 layeredDirectLight(Surface surface, vec3 light) {
    float nDotL = max(dot(surface.normal, light), 0.0);
    float nDotV = max(dot(surface.normal, surface.view), 0.0001);
    vec3 halfway = safeNormal(light + surface.view);
    float nDotH = max(dot(surface.normal, halfway), 0.0);
    float alpha = surface.roughness * surface.roughness;
    float alphaSquared = alpha * alpha;
    float grazing = pow(1.0 - clamp(dot(surface.view, halfway), 0.0, 1.0), 5.0);
    float lobe = distributionGgx(nDotH, alphaSquared) * visibilityGgx(nDotL, nDotV, alphaSquared);
    vec3 dielectric = surface.dielectricF0 + (surface.dielectricF90 - surface.dielectricF0) * grazing;
    vec3 metal = surface.albedo + (1.0 - surface.albedo) * grazing;
    vec3 diffuse = (1.0 - maximum(dielectric)) * (1.0 - surface.transmission) * surface.albedo / 3.14159265;
    vec3 color = mix(diffuse + dielectric * lobe, metal * lobe, surface.metallic);
    if (hasLayer(LAYER_SHEEN)) {
        float scale = min(surface.sheenScale,
                1.0 - maximum(surface.sheenColor) * sheenAlbedo(nDotL, surface.sheenRoughness));
        color = color * scale + surface.sheenColor * sheenBrdf(nDotL, nDotV, nDotH, surface.sheenRoughness);
    }
    color *= nDotL;
    if (surface.coatFresnel > 0.0) {
        float coatNDotL = max(dot(surface.coatNormal, light), 0.0);
        float coatNDotV = max(dot(surface.coatNormal, surface.view), 0.0001);
        float coatAlpha = surface.coatRoughness * surface.coatRoughness;
        coatAlpha *= coatAlpha;
        float coat = distributionGgx(max(dot(surface.coatNormal, halfway), 0.0), coatAlpha)
                * visibilityGgx(coatNDotL, coatNDotV, coatAlpha) * coatNDotL;
        color = mix(color, vec3(coat), surface.coatFresnel);
    }
    return color;
}

vec3 dielectricResponse(Surface surface) {
    vec2 integrated = environmentResponse(max(dot(surface.normal, surface.view), 0.0), surface.roughness);
    return max(surface.dielectricF0 * integrated.x + surface.dielectricF90 * integrated.y, vec3(0.0));
}

vec3 layeredAmbient(Surface surface, float irradiance) {
    vec2 integrated = environmentResponse(max(dot(surface.normal, surface.view), 0.0), surface.roughness);
    vec3 metal = max(surface.albedo * integrated.x + integrated.y, vec3(0.0));
    vec3 response = mix(dielectricResponse(surface), metal, surface.metallic);
    vec3 color = surface.albedo * (1.0 - surface.metallic) * (1.0 - surface.transmission) * irradiance
            + environmentRadiance(reflect(-surface.view, surface.normal), surface.roughness)
            * response * EnvironmentStrength;
    if (hasLayer(LAYER_SHEEN)) {
        vec3 around = environmentRadiance(reflect(-surface.view, surface.normal), max(surface.sheenRoughness, 0.5));
        float albedo = sheenAlbedo(max(dot(surface.normal, surface.view), 0.0001), surface.sheenRoughness);
        color = color * surface.sheenScale
                + surface.sheenColor * albedo * (around * EnvironmentStrength + irradiance);
    }
    if (surface.coatFresnel > 0.0) {
        vec3 reflection = environmentRadiance(reflect(-surface.view, surface.coatNormal), surface.coatRoughness);
        color = mix(color, reflection * EnvironmentStrength, surface.coatFresnel);
    }
    return color;
}

vec4 cubicWeights(float x) {
    float inverse = 1.0 - x;
    vec4 weights;
    weights.x = inverse * inverse * inverse;
    weights.y = 3.0 * x * x * x - 6.0 * x * x + 4.0;
    weights.w = x * x * x;
    weights.z = 6.0 - weights.x - weights.y - weights.w;
    return weights / 6.0;
}

// B-spline filtering hides the texel grid of coarse mips behind rough glass.
vec3 blurredScene(vec2 uv, float level) {
    vec2 size = vec2(textureSize(SceneColor, int(level)));
    vec2 texel = uv * size - 0.5;
    vec2 base = floor(texel);
    vec2 fraction = texel - base;
    vec4 x = cubicWeights(fraction.x);
    vec4 y = cubicWeights(fraction.y);
    vec4 sums = vec4(x.xz + x.yw, y.xz + y.yw);
    vec4 centers = vec4(base.xx + vec2(-0.5, 1.5), base.yy + vec2(-0.5, 1.5)) + vec4(x.yw, y.yw) / sums;
    centers /= size.xxyy;
    vec2 low = SceneRegion.xy;
    vec2 high = SceneRegion.zw;
    vec3 a = textureLod(SceneColor, clamp(centers.xz, low, high), level).rgb;
    vec3 b = textureLod(SceneColor, clamp(centers.yz, low, high), level).rgb;
    vec3 c = textureLod(SceneColor, clamp(centers.xw, low, high), level).rgb;
    vec3 d = textureLod(SceneColor, clamp(centers.yw, low, high), level).rgb;
    float across = sums.x / (sums.x + sums.y);
    return mix(mix(d, c, across), mix(b, a, across), sums.z / (sums.z + sums.w));
}

vec3 sceneRadiance(vec2 uv, float roughness) {
    uv = clamp(uv, SceneRegion.xy, SceneRegion.zw);
    // A half-size copy starts one level blurrier.
    float halved = log2(SceneViewport.z / float(textureSize(SceneColor, 0).x));
    float lod = clamp(log2(SceneViewport.z) * roughness - halved, 0.0, SceneMaxLod);
    if (lod < 0.05) return toLinear(textureLod(SceneColor, uv, 0.0).rgb);
    float lower = floor(lod);
    return toLinear(mix(blurredScene(uv, lower), blurredScene(uv, min(lower + 1.0, SceneMaxLod)), lod - lower));
}

vec3 transmittedLight(Surface surface, vec3 light, out float passed) {
    vec3 ray = refract(-surface.view, surface.normal, RefractionRatio);
    // GUI transforms scale meshes to pixels, so previews measure absorption in mesh units.
    float distance = surface.thickness * (GuiMode == 1 ? 1.0 : thicknessScale);
    vec3 tint = surface.albedo * exp(-Layers[20].rgb * distance);
    vec3 weight = vec3(surface.transmission * (1.0 - maximum(dielectricResponse(surface)))
            * surface.sheenScale * (1.0 - surface.coatFresnel));
    if (TransmissionMode != TRANSMISSION_SCENE) {
        float neutral = min(tint.r, min(tint.g, tint.b));
        passed = weight.r * neutral;
        return weight * (tint - neutral) * environmentRadiance(-surface.view, 1.0) * light;
    }
    vec2 uv = (gl_FragCoord.xy - SceneViewport.xy) / SceneViewport.zw;
    if (distance > 0.0) {
        vec4 exit = ProjMat * vec4(viewPosition + ray * distance, 1.0);
        if (exit.w > 0.0) uv = exit.xy / exit.w * 0.5 + 0.5;
    }
    passed = dot(weight * tint, vec3(1.0 / 3.0));
    // An index near one barely scatters, however rough the surface is.
    return weight * tint * sceneRadiance(uv, surface.blur * Layers[19].w);
}
