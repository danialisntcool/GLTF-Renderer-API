out vec4 fragColor;

void main() {
    // Texture reads and derivatives are undefined after a discard, so it waits until they are done.
    bool dropped = false;
#ifdef GLTF_DISSOLVE
    float threshold = fract(52.9829189 * fract(dot(floor(gl_FragCoord.xy), vec2(0.06711056, 0.00583715))));
    float dissolve = lightMapColor.a;
    // Values below zero keep the pixels that the matching positive value drops.
    dropped = dissolve > 0.0 ? threshold >= dissolve : threshold < -dissolve;
#endif
    vec2 baseUv = transformedUv(TextureCoordinateSets.x, BaseColorUvTransform, BaseColorUvRotation);
    vec4 baseSample = HasBaseColorTexture == 1 ? texture(Sampler0, baseUv) : vec4(1.0);
    vec3 baseLinear = BaseColorDecodedSrgb == 1 ? baseSample.rgb : toLinear(baseSample.rgb);
    vec4 baseColor = vec4(baseLinear, baseSample.a) * vertexColor * BaseColorFactor;
#ifdef GLTF_CHANNEL
    float coverage = baseColor.a;
    if (Channel == 0) {
        fragColor = FlatColor;
        return;
    }
#endif
    baseColor.rgb *= toLinear(ColorModulator.rgb);
    if (AlphaMode == 1 && HasBaseColorTexture == 1) baseColor.a = distantAlpha(baseColor.a, baseUv);
    dropped = dropped || baseColor.a * (AlphaMode == 2 ? ColorModulator.a : 1.0) < AlphaCutoff;
    baseColor.a = (AlphaMode == 2 ? baseColor.a : 1.0) * ColorModulator.a;
#ifdef GLTF_CHANNEL
    if (IsUnlit == 1 && Channel < 0) {
#else
    if (IsUnlit == 1) {
#endif
        if (dropped) discard;
        vec3 outputColor = withOverlay(toSrgb(baseColor.rgb), vec3(1.0), 1.0);
        fragColor = GuiMode == 1 ? vec4(outputColor, baseColor.a)
                : linear_fog(vec4(outputColor, baseColor.a), vertexDistance, FogStart, FogEnd, FogColor);
        return;
    }

    vec2 metallicUv = transformedUv(TextureCoordinateSets.y, MetallicRoughnessUvTransform, MetallicRoughnessUvRotation);
    vec4 metallicRoughness = HasMetallicRoughnessTexture == 1 ? texture(Sampler1, metallicUv) : vec4(1.0);
    Surface surface;
    surface.albedo = baseColor.rgb;
    surface.metallic = clamp(MetallicFactor * metallicRoughness.b, 0.0, 1.0);
    surface.blur = clamp(RoughnessFactor * metallicRoughness.g, 0.0, 1.0);
    surface.roughness = max(surface.blur, 0.04);

    float facing = gl_FrontFacing ? 1.0 : -1.0;
    vec2 normalUv = transformedUv(TextureCoordinateSets.z, NormalUvTransform, NormalUvRotation);
    surface.normal = safeNormal(viewNormal);
    if (HasNormalTexture == 1) {
        vec3 sampled = texture(Sampler3, normalUv).xyz * 2.0 - 1.0;
        sampled.xy *= NormalScale;
        surface.normal = mappedNormal(sampled, normalUv, true);
    }
    surface.normal *= facing;
    surface.roughness = filteredRoughness(surface.roughness, surface.normal);
    surface.view = GuiMode == 1 ? vec3(0.0, 0.0, 1.0) : safeNormal(-viewPosition);
    readLayers(surface, facing);
    float sampledOcclusion = OcclusionSource == 2 ? metallicRoughness.r : 1.0;
    if (OcclusionSource == 1) {
        vec2 occlusionUv = transformedUv(TextureCoordinateSets.w, OcclusionUvTransform, OcclusionUvRotation);
        sampledOcclusion = texture(Sampler4, occlusionUv).r;
    }
    vec2 emissiveUv = transformedUv(EmissiveTextureCoordinateSet, EmissiveUvTransform, EmissiveUvRotation);
    vec3 emissiveSample = HasEmissiveTexture == 1 ? texture(Sampler5, emissiveUv).rgb : vec3(1.0);
#ifndef GLTF_CHANNEL
    if (dropped) discard;
#endif
    vec3 direct = vec3(0.0);
    if (dot(Light0_Direction, Light0_Direction) > 0.00000001) {
        direct += layeredDirectLight(surface, safeNormal(Light0_Direction));
    }
    if (dot(Light1_Direction, Light1_Direction) > 0.00000001) {
        direct += layeredDirectLight(surface, safeNormal(Light1_Direction));
    }
    vec3 ambient = layeredAmbient(surface, GuiMode == 1 ? 0.3 : 0.2);

    float occlusion = mix(1.0, sampledOcclusion, OcclusionStrength);
    vec3 emissive = (EmissiveDecodedSrgb == 1 ? emissiveSample : toLinear(emissiveSample)) * EmissiveFactor;

#ifdef GLTF_CHANNEL
    // A runtime branch keeps every material uniform in use, so the usual setup code works.
    if (Channel > 0) {
        fragColor = vec4(channelColor(surface, coverage, occlusion, emissive), 1.0);
        if (dropped) discard;
        return;
    }
    if (dropped) discard;
#endif
    vec3 light = toLinear(lightMapColor.rgb);
    vec3 lit = (direct * 1.9 + ambient * occlusion) * light + emissive * (1.0 - surface.coatFresnel);
    float passed = 0.0;
    if (surface.transmission > 0.0) lit += transmittedLight(surface, light, passed);

    float alpha = baseColor.a;
    vec4 fog = FogColor;
    // The scene copy already carries its own fog. Blended glass writes premultiplied color.
    if (TransmissionMode == TRANSMISSION_BLENDED) {
        lit *= baseColor.a;
        alpha *= 1.0 - passed;
        if (alpha < 1.0 / 255.0) discard;
        fog.rgb *= alpha;
    } else {
        fog.a *= 1.0 - passed;
    }
    vec3 outputColor = withOverlay(toSrgb(lit), lightMapColor.rgb, TransmissionMode == TRANSMISSION_BLENDED ? alpha : 1.0);
    fragColor = GuiMode == 1 ? vec4(outputColor, alpha)
            : linear_fog(vec4(outputColor, alpha), vertexDistance, FogStart, FogEnd, fog);
}
