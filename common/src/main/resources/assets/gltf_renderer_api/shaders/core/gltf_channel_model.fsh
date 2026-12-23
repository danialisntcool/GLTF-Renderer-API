#version 150
#define GLTF_EXTENDED
#define GLTF_CHANNEL

#moj_import <fog.glsl>
#moj_import <gltf_renderer_api:gltf_material.glsl>
#moj_import <gltf_renderer_api:gltf_layers.glsl>

uniform int Channel;
uniform vec4 FlatColor;

vec3 channelColor(Surface surface, float coverage, float occlusion, vec3 emissive) {
    if (Channel == 1) return toSrgb(surface.albedo);
    if (Channel == 2) return vec3(coverage);
    if (Channel == 3) return vec3(surface.metallic);
    if (Channel == 4) return vec3(surface.blur);
    if (Channel == 5) return surface.normal * 0.5 + 0.5;
    if (Channel == 6) return vec3(occlusion);
    if (Channel == 7) return toSrgb(emissive);
    if (Channel == 8) return toSrgb(vertexColor.rgb);
    vec4 coat = Layers[18];
    if (Channel == 9) return vec3(hasLayer(1 << 0) ? coat.x * texture(LayerClearcoat, layerUv(0)).r : coat.x);
    if (Channel == 10) return vec3(hasLayer(PACKED_CLEARCOAT) ? coat.y * texture(LayerClearcoat, layerUv(0)).g
            : hasLayer(1 << 1) ? coat.y * texture(LayerClearcoatRoughness, layerUv(1)).g : coat.y);
    if (Channel == 11) return surface.coatNormal * 0.5 + 0.5;
    if (Channel == 12) return vec3(surface.transmission);
    if (Channel == 13) return vec3(Layers[19].x > 0.0 ? surface.thickness / Layers[19].x : 0.0);
    if (Channel == 14) return toSrgb(surface.sheenColor);
    if (Channel == 15) return vec3(surface.sheenRoughness);
    if (Channel == 16) return vec3(surface.dielectricF90);
    if (Channel == 17) return toSrgb(min(surface.dielectricF0 / max(Layers[19].y * surface.dielectricF90, 1e-5), vec3(1.0)));
    vec2 cell = floor(primaryTextureCoordinates * 8.0);
    float checker = mod(cell.x + cell.y, 2.0);
    return vec3(fract(primaryTextureCoordinates), 0.25) * mix(0.55, 1.0, checker);
}

#moj_import <gltf_renderer_api:gltf_layered.glsl>