#version 330 core
layout (location = 0) in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform ivec2 Levels;
struct Look { vec4 tint; float light; };
out vec4 tint;
out vec2 uv;
Look look(vec4 color) { return Look(color, float(UV2.x) / float(Levels.x)); }
void main() {
    Look found = look(Color);
    vec3 side = normalize(mat3(ModelViewMat) * Normal);
    tint = vec4(found.tint.rgb * (side * 0.35 + 0.6) * found.light + vec3(0.0, 0.0, float(UV1.x) / float(Levels.y)), 1.0);
    uv = UV0;
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
