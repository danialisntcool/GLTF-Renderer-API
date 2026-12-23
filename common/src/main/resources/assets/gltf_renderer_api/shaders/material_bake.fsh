#version 150

in vec2 uv;
out vec4 result;
uniform sampler2D source0, source1, source2, source3, source4;
uniform sampler2D source5, source6, source7, source8, source9;
uniform vec4 transforms[10], baseUv;
uniform vec2 rotations[10], baseRotation;
uniform vec4 factors, emission, specular, layers;
uniform int kind, present;
uniform float alpha;
uniform vec3 tint;
uniform bool lab;

vec2 rotateUv(vec2 p, vec2 cs) {
    return vec2(cs.x*p.x + cs.y*p.y, cs.x*p.y - cs.y*p.x);
}

vec4 fetchMap(sampler2D image, int slot, vec2 p) {
    if ((present & (1 << slot)) == 0)
        return slot == 2 ? vec4(128.0 / 255.0, 128.0 / 255.0, 1.0, 1.0) : vec4(1.0);
    vec4 t = transforms[slot];
    return textureLod(image, t.xy + rotateUv(p * t.zw, rotations[slot]), 0.0);
}

vec3 toLinear(vec3 value) {
    return mix(value / 12.92, pow((value + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), value));
}

vec3 toSrgb(vec3 value) {
    return mix(value * 12.92, 1.055 * pow(value, vec3(1.0 / 2.4)) - 0.055, step(vec3(0.0031308), value));
}

void main() {
    vec2 p = rotateUv(uv - baseUv.xy, baseRotation * vec2(1.0, -1.0)) / baseUv.zw;
    vec3 e = emission.rgb * toLinear(fetchMap(source4, 4, p).rgb);
    float brightest = max(max(e.r, e.g), e.b);
    float glow = clamp(brightest, 0.0, 1.0);
    if (kind == 0) {
        result = (present & 1) == 0 ? vec4(1.0) : textureLod(source0, uv, 0.0);
        if (max(max(emission.r, emission.g), emission.b) > 0.0 || tint != vec3(1.0)) {
            // Packs store one emission strength and take its hue from the base colour.
            vec3 albedo = toLinear(result.rgb) * tint;
            if (glow > 0.0) albedo = mix(albedo, e / brightest, glow);
            result.rgb = toSrgb(clamp(albedo, 0.0, 1.0));
        }
        if (result.a * alpha < layers.w) result.a = 0.0;
        if ((present & 128) != 0) result.a *= 1.0 - layers.z * fetchMap(source7, 7, p).r;
        return;
    }
    if (kind == 1) {
        vec3 n = fetchMap(source2, 2, p).xyz * 2.0 - 1.0;
        n.xy *= factors.z;
        if (dot(n,n) > 0.0) n = normalize(n);
        float ao = mix(1.0, fetchMap(source3, 3, p).r, factors.w);
        result = vec4(0.5 + n.x * 0.5, 0.5 + n.y * (lab ? -0.5 : 0.5), lab ? ao : 0.5 + n.z * 0.5, 1.0);
        return;
    }
    vec2 mr = clamp(factors.xy * fetchMap(source1, 1, p).gb, 0.0, 1.0);
    float luminance = dot(specular.rgb * toLinear(fetchMap(source9, 9, p).rgb), vec3(0.2126, 0.7152, 0.0722));
    float reflectance = min(1.0, emission.a * luminance) * specular.a * fetchMap(source8, 8, p).a;
    float coat = 0.04 * layers.x * fetchMap(source5, 5, p).r;
    if (coat > 0.0) {
        mr.x = mix(mr.x, layers.y * fetchMap(source6, 6, p).g, coat / (coat + mix(reflectance, 0.9, mr.y)));
        reflectance = 1.0 - (1.0 - reflectance) * (1.0 - coat);
    }
    float green = mr.y >= 0.5 ? 1.0 : min(229.0 / 255.0, reflectance + mr.y * max(0.0, 0.9 - reflectance));
    result = lab ? vec4(1.0 - mr.x, green, 0.0, glow * (254.0 / 255.0)) : vec4(1.0 - mr.x, mr.y, glow, 1.0);
}
