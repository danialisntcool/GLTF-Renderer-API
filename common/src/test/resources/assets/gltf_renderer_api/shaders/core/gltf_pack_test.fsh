#version 330 core
in vec4 tint;
in vec2 uv;
uniform sampler2D Sampler0;
uniform vec4 ColorModulator;
layout (location = 0) out vec4 result;
void main() {
    result = texture(Sampler0, uv) * tint * ColorModulator;
}
