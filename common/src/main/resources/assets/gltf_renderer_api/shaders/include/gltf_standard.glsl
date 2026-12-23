out vec4 fragColor;

vec3 directLight(vec3 normal, vec3 view, vec3 light, vec3 albedo, float metallic, float roughness) {
    float nDotL = max(dot(normal, light), 0.0);
    float nDotV = max(dot(normal, view), 0.0001);
    vec3 halfway = safeNormal(light + view);
    float vDotH = clamp(dot(view, halfway), 0.0, 1.0);
    float alpha = roughness * roughness;
    float alphaSquared = alpha * alpha;
    float distribution = distributionGgx(max(dot(normal, halfway), 0.0), alphaSquared);
    float visibility = visibilityGgx(nDotL, nDotV, alphaSquared);
    vec3 f0 = mix(vec3(0.04), albedo, metallic);
    vec3 fresnel = f0 + (1.0 - f0) * pow(1.0 - vDotH, 5.0);
    vec3 diffuse = (1.0 - fresnel) * (1.0 - metallic) * albedo / 3.14159265;
    return (diffuse + fresnel * distribution * visibility) * nDotL;
}

vec3 environmentLight(vec3 normal, vec3 view, vec3 albedo, float metallic, float roughness) {
    vec3 radiance = environmentRadiance(reflect(-view, normal), roughness);
    vec3 f0 = mix(vec3(0.04), albedo, metallic);
    vec2 integrated = environmentResponse(max(dot(normal, view), 0.0), roughness);
    return radiance * max(f0 * integrated.x + integrated.y, vec3(0.0)) * EnvironmentStrength;
}

void main() {
    vec2 baseUv = transformedUv(TextureCoordinateSets.x, BaseColorUvTransform, BaseColorUvRotation);
    vec4 baseSample = HasBaseColorTexture == 1 ? texture(Sampler0, baseUv) : vec4(1.0);
    vec3 baseLinear = BaseColorDecodedSrgb == 1 ? baseSample.rgb : toLinear(baseSample.rgb);
    vec4 baseColor = vec4(baseLinear, baseSample.a) * vertexColor * BaseColorFactor;
    baseColor.rgb *= toLinear(ColorModulator.rgb);
    if (AlphaMode == 1 && HasBaseColorTexture == 1) baseColor.a = distantAlpha(baseColor.a, baseUv);
    // Texture reads and derivatives are undefined after a discard, so it waits until they are done.
    bool dropped = baseColor.a * (AlphaMode == 2 ? ColorModulator.a : 1.0) < AlphaCutoff;
    baseColor.a = (AlphaMode == 2 ? baseColor.a : 1.0) * ColorModulator.a;
    if (IsUnlit == 1) {
        if (dropped) discard;
        vec3 outputColor = withOverlay(toSrgb(baseColor.rgb), vec3(1.0), 1.0);
        fragColor = GuiMode == 1 ? vec4(outputColor, baseColor.a)
                : linear_fog(vec4(outputColor, baseColor.a), vertexDistance, FogStart, FogEnd, FogColor);
        return;
    }

    vec2 metallicUv = transformedUv(TextureCoordinateSets.y, MetallicRoughnessUvTransform, MetallicRoughnessUvRotation);
    vec4 metallicRoughness = HasMetallicRoughnessTexture == 1 ? texture(Sampler1, metallicUv) : vec4(1.0);
    float metallic = clamp(MetallicFactor * metallicRoughness.b, 0.0, 1.0);
    float roughness = clamp(RoughnessFactor * metallicRoughness.g, 0.04, 1.0);

    vec2 normalUv = transformedUv(TextureCoordinateSets.z, NormalUvTransform, NormalUvRotation);
    vec3 normal = safeNormal(viewNormal);
    if (HasNormalTexture == 1) {
        vec3 sampled = texture(Sampler3, normalUv).xyz * 2.0 - 1.0;
        sampled.xy *= NormalScale;
        #ifdef GLTF_EXTENDED
        normal = mappedNormal(sampled, normalUv, true);
#else
        normal = derivedNormal(sampled, normalUv);
#endif
    }
    if (!gl_FrontFacing) normal = -normal;
    vec3 normalDx = dFdx(normal);
    vec3 normalDy = dFdy(normal);
    float normalVariance = min(0.25, 0.25 * (dot(normalDx, normalDx) + dot(normalDy, normalDy)));
    roughness = sqrt(min(1.0, roughness * roughness + normalVariance));
    float sampledOcclusion = OcclusionSource == 2 ? metallicRoughness.r : 1.0;
    if (OcclusionSource == 1) {
        vec2 occlusionUv = transformedUv(TextureCoordinateSets.w, OcclusionUvTransform, OcclusionUvRotation);
        sampledOcclusion = texture(Sampler4, occlusionUv).r;
    }
    vec2 emissiveUv = transformedUv(EmissiveTextureCoordinateSet, EmissiveUvTransform, EmissiveUvRotation);
    vec3 emissiveSample = HasEmissiveTexture == 1 ? texture(Sampler5, emissiveUv).rgb : vec3(1.0);
    if (dropped) discard;
    vec3 viewDirection = GuiMode == 1 ? vec3(0.0, 0.0, 1.0) : safeNormal(-viewPosition);
    vec3 direct = vec3(0.0);
    if (dot(Light0_Direction, Light0_Direction) > 0.00000001) {
        direct += directLight(normal, viewDirection, safeNormal(Light0_Direction), baseColor.rgb, metallic, roughness);
    }
    if (dot(Light1_Direction, Light1_Direction) > 0.00000001) {
        direct += directLight(normal, viewDirection, safeNormal(Light1_Direction), baseColor.rgb, metallic, roughness);
    }
    vec3 ambient = baseColor.rgb * (1.0 - metallic) * (GuiMode == 1 ? 0.3 : 0.2)
            + environmentLight(normal, viewDirection, baseColor.rgb, metallic, roughness);

    float occlusion = mix(1.0, sampledOcclusion, OcclusionStrength);
    vec3 emissive = (EmissiveDecodedSrgb == 1 ? emissiveSample : toLinear(emissiveSample)) * EmissiveFactor;

    vec3 lit = (direct * 1.9 + ambient * occlusion) * toLinear(lightMapColor.rgb) + emissive;
    vec3 outputColor = withOverlay(toSrgb(lit), lightMapColor.rgb, 1.0);
    fragColor = GuiMode == 1 ? vec4(outputColor, baseColor.a)
            : linear_fog(vec4(outputColor, baseColor.a), vertexDistance, FogStart, FogEnd, FogColor);
}
