#version 150

uniform sampler2D Depth;
uniform ivec2 Origin;
uniform ivec2 Extent;

out vec2 tile;

void main() {
    ivec2 first = ivec2(gl_FragCoord.xy) * 8;
    tile = vec2(0.0, 1.0);
    for (int y = 0; y < 8; ++y) {
        for (int x = 0; x < 8; ++x) {
            float depth = texelFetch(Depth, Origin + min(first + ivec2(x, y), Extent - 1), 0).r;
            tile = vec2(max(tile.x, depth), min(tile.y, depth));
        }
    }
}
