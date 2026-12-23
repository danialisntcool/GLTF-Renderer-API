#version 150

#moj_import <fog.glsl>

uniform sampler2D Sampler0;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;

in float vertexDistance;
flat in vec3 light;
in vec2 texCoord;

out vec4 fragColor;

void main() {
    vec4 color = texture(Sampler0, texCoord);
    if (color.a < 0.5) discard;
    fragColor = linear_fog(vec4(color.rgb / color.a * light, 1.0), vertexDistance, FogStart, FogEnd, FogColor);
}
