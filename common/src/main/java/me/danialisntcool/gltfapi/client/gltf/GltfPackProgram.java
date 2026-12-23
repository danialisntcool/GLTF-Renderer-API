package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.logging.LogUtils;
import me.danialisntcool.gltfapi.GltfRendererApi;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import net.minecraft.client.renderer.ShaderInstance;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// A copy of the shader pack's linked program whose vertex inputs come from instance data. The driver hands out the source.
final class GltfPackProgram {
    static final int JOINTS = 13, WEIGHTS = 14, VERTEX = 15;
    private static final int COMPLETION_STATUS = 0x91B1;
    private static final int MAX_VALUES = 512;
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<ShaderInstance, GltfPackProgram> PROGRAMS = new java.util.IdentityHashMap<>();
    private static final int MAX_PROGRAMS = 64;
    private static final Pattern MAIN = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void)?\\s*\\)");
    private static final Pattern OUTPUT = Pattern.compile("\\bout\\s+\\w+\\s+(\\w+)");
    private static final Pattern VERSION = Pattern.compile("#version\\s+(\\d+)");
    private static final Pattern OWN_NAMES = Pattern.compile("\\b(Sampler8|Sampler9|HasSkin|MorphCount|MorphStride|morphDelta|jointMatrix|skinMatrix|normalTransform|deform|copyTint)\\b");
    private static final List<String> REPLACED = List.of("Position", "Color", "Normal", "UV1", "UV2", "at_tangent");
    private static boolean unavailable;

    private final int original;
    private final int program;
    private final int vertexShader;
    private final List<Value> values = new ArrayList<>();
    private boolean ready;
    private boolean patches;
    private int instanceBase, poseBase, skinMode, morphCount, morphStride;
    private int dataUnit, morphUnit;
    private int previousData, previousMorphs, previousActive;

    private record Value(int from, int to, int type) {
    }

    private GltfPackProgram(int original) throws IOException {
        this.original = original;
        var attributes = attributes(original);
        int[] count = new int[1], shaders = new int[16];
        GL20.glGetAttachedShaders(original, count, shaders);
        String source = null;
        for (int index = 0; index < count[0]; index++) {
            if (GL20.glGetShaderi(shaders[index], GL20.GL_SHADER_TYPE) == GL20.GL_VERTEX_SHADER) source = GL20.glGetShaderSource(shaders[index]);
        }
        if (source == null) throw new IOException("The program has no readable vertex shader");
        String rewritten = rewrite(source, attributes.keySet());
        vertexShader = GL20.glCreateShader(GL20.GL_VERTEX_SHADER);
        program = GL20.glCreateProgram();
        GL20.glShaderSource(vertexShader, rewritten);
        GL20.glCompileShader(vertexShader);
        GL20.glAttachShader(program, vertexShader);
        for (int index = 0; index < count[0]; index++) {
            int type = GL20.glGetShaderi(shaders[index], GL20.GL_SHADER_TYPE);
            if (type == GL20.GL_VERTEX_SHADER) continue;
            GL20.glAttachShader(program, shaders[index]);
            patches |= type == GL40.GL_TESS_CONTROL_SHADER || type == GL40.GL_TESS_EVALUATION_SHADER;
            if (type != GL20.GL_FRAGMENT_SHADER) continue;
            Matcher outputs = OUTPUT.matcher(GL20.glGetShaderSource(shaders[index]));
            while (outputs.find()) {
                int location = GL30.glGetFragDataLocation(original, outputs.group(1));
                if (location >= 0) GL30.glBindFragDataLocation(program, location, outputs.group(1));
            }
        }
        attributes.forEach((name, location) -> GL20.glBindAttribLocation(program, location, replaced(name) ? input(name) : name));
        GL20.glBindAttribLocation(program, JOINTS, "gltf_Joints");
        GL20.glBindAttribLocation(program, WEIGHTS, "gltf_Weights");
        GL20.glBindAttribLocation(program, VERTEX, "gltf_Vertex");
        GL20.glLinkProgram(program);
    }

    static boolean available() {
        return !unavailable && GltfClientConfig.PACK_INSTANCING.get() && GL.getCapabilities().OpenGL32;
    }

    static GltfPackProgram of(ShaderInstance shader) {
        if (!available()) return null;
        int original = shader.getId();
        try {
            GltfPackProgram found = PROGRAMS.get(shader);
            if (found == null || found.original != original) {
                if (PROGRAMS.size() >= MAX_PROGRAMS) clear();
                PROGRAMS.put(shader, found = new GltfPackProgram(original));
            }
            return found.finished() ? found : null;
        } catch (IOException | RuntimeException failure) {
            clear();
            unavailable = true;
            LOGGER.warn("Models are drawn one by one with this shader pack. Support: {}", GltfRendererApi.SUPPORT_URL, failure);
            return null;
        }
    }

    private boolean finished() throws IOException {
        if (ready) return true;
        var capabilities = GL.getCapabilities();
        if ((capabilities.GL_KHR_parallel_shader_compile || capabilities.GL_ARB_parallel_shader_compile)
                && GL20.glGetProgrami(program, COMPLETION_STATUS) == 0) return false;
        if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0) {
            throw new IOException(GL20.glGetProgramInfoLog(program) + GL20.glGetShaderInfoLog(vertexShader));
        }
        int units = GL11.glGetInteger(GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS);
        dataUnit = units - 1;
        morphUnit = units - 2;
        instanceBase = GL20.glGetUniformLocation(program, "gltf_InstanceBase");
        poseBase = GL20.glGetUniformLocation(program, "gltf_PoseBase");
        skinMode = GL20.glGetUniformLocation(program, "gltf_HasSkin");
        morphCount = GL20.glGetUniformLocation(program, "gltf_MorphCount");
        morphStride = GL20.glGetUniformLocation(program, "gltf_MorphStride");
        int before = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        GlStateManager._glUseProgram(program);
        GL20.glUniform1i(GL20.glGetUniformLocation(program, "gltf_Sampler8"), dataUnit);
        GL20.glUniform1i(GL20.glGetUniformLocation(program, "gltf_Sampler9"), morphUnit);
        GlStateManager._glUseProgram(before);
        findValues();
        int blocks = GL20.glGetProgrami(program, GL31.GL_ACTIVE_UNIFORM_BLOCKS);
        for (int block = 0; block < blocks; block++) {
            int from = GL31.glGetUniformBlockIndex(original, GL31.glGetActiveUniformBlockName(program, block));
            if (from != GL31.GL_INVALID_INDEX) GL31.glUniformBlockBinding(program, block, GL31.glGetActiveUniformBlocki(original, from, GL31.GL_UNIFORM_BLOCK_BINDING));
        }
        return ready = true;
    }

    private static Map<String, Integer> attributes(int program) throws IOException {
        var result = new LinkedHashMap<String, Integer>();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var size = stack.mallocInt(1);
            var type = stack.mallocInt(1);
            for (int index = GL20.glGetProgrami(program, GL20.GL_ACTIVE_ATTRIBUTES) - 1; index >= 0; index--) {
                String name = GL20.glGetActiveAttrib(program, index, size, type);
                if (name.startsWith("gl_")) continue;
                int location = GL20.glGetAttribLocation(program, name);
                if (location >= JOINTS) throw new IOException("The program uses too many vertex inputs");
                result.put(name, location);
            }
        }
        if (result.keySet().stream().noneMatch(name -> plain(name).equals("Position"))) throw new IOException("The program has no position input");
        return result;
    }

    private static String plain(String name) {
        return name.startsWith("iris_") ? name.substring(5) : name;
    }

    private static boolean replaced(String name) {
        return REPLACED.contains(plain(name));
    }

    private static String input(String name) {
        return "gltf_In_" + name;
    }

    static String rewrite(String source, java.util.Collection<String> attributes) throws IOException {
        Matcher version = VERSION.matcher(source);
        if (!version.find() || Integer.parseInt(version.group(1)) < 150) throw new IOException("The shader language is too old");
        if (source.contains("gl_InstanceID")) throw new IOException("The program draws instances on its own");
        var names = new HashMap<String, String>();
        var types = new HashMap<String, String>();
        for (String name : attributes) {
            if (!replaced(name)) continue;
            Matcher input = Pattern.compile("(?m)(?:layout\\s*\\([^)]*\\)\\s*)?\\b(?:in|attribute)\\s+(\\w+)\\s+" + name + "\\s*;").matcher(source);
            if (!input.find()) throw new IOException("The input " + name + " has an unknown form");
            String type = input.group(1);
            source = source.substring(0, input.start()) + "in " + type + " " + input(name) + "; " + type + " " + name + ";" + source.substring(input.end());
            names.put(plain(name), name);
            types.put(plain(name), type);
        }
        Matcher main = MAIN.matcher(source);
        if (!main.find()) throw new IOException("The program has no main function");
        source = source.substring(0, main.start()) + "void gltf_PackMain()" + source.substring(main.end());
        if (MAIN.matcher(source).find()) throw new IOException("The program has several main functions");
        var code = new StringBuilder(source).append("\n").append(OWN_NAMES.matcher(resource("include/gltf_pose.glsl") + resource("include/gltf_tint.glsl")).replaceAll("gltf_$1"))
                .append(resource("include/gltf_instance.glsl"));
        code.append("void main() {\n    gltf_place(").append(input(names.get("Position"))).append(".xyz, ")
                .append(names.containsKey("Normal") ? input(names.get("Normal")) + ".xyz" : "vec3(0.0, 1.0, 0.0)").append(", ")
                .append(names.containsKey("at_tangent") ? input(names.get("at_tangent")) : "vec4(0.0)").append(");\n");
        set(code, names, types, "Position", types.get("Position").equals("vec4") ? "vec4(gltf_Position, 1.0)" : "gltf_Position");
        set(code, names, types, "Normal", types.getOrDefault("Normal", "").equals("vec4") ? "vec4(gltf_Normal, 0.0)" : "gltf_Normal");
        set(code, names, types, "at_tangent", "gltf_Tangent");
        if (names.containsKey("Color") && !types.get("Color").equals("vec4")) throw new IOException("The vertex colour has an unknown form");
        set(code, names, types, "Color", "gltf_tinted(" + input(names.get("Color")) + ")");
        set(code, names, types, "UV1", types.get("UV1") + "(gltf_Lighting.zw)");
        set(code, names, types, "UV2", types.get("UV2") + "(gltf_Lighting.xy)");
        return code.append("    gltf_PackMain();\n}\n").toString();
    }

    private static void set(StringBuilder code, Map<String, String> names, Map<String, String> types, String name, String value) {
        if (names.containsKey(name)) code.append("    ").append(names.get(name)).append(" = ").append(value).append(";\n");
    }

    private static String resource(String file) throws IOException {
        try (var input = GltfPackProgram.class.getResourceAsStream("/assets/gltf_renderer_api/shaders/" + file)) {
            if (input == null) throw new IOException("Missing " + file);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private void findValues() throws IOException {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var size = stack.mallocInt(1);
            var type = stack.mallocInt(1);
            for (int index = GL20.glGetProgrami(program, GL20.GL_ACTIVE_UNIFORMS) - 1; index >= 0; index--) {
                String name = GL20.glGetActiveUniform(program, index, size, type);
                if (name.startsWith("gltf_")) continue;
                String base = name.endsWith("[0]") ? name.substring(0, name.length() - 3) : name;
                for (int element = 0; element < size.get(0); element++) {
                    String each = size.get(0) == 1 ? name : base + "[" + element + "]";
                    int from = GL20.glGetUniformLocation(original, each), to = GL20.glGetUniformLocation(program, each);
                    if (from >= 0 && to >= 0) values.add(new Value(from, to, type.get(0)));
                }
            }
        }
        if (values.size() > MAX_VALUES) throw new IOException("The program has too many settings");
    }

    // The original has to be applied first. Its current values are copied, because only the pack knows how to compute them.
    void begin(int instances) {
        GlStateManager._glUseProgram(program);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var floats = stack.mallocFloat(16);
            var integers = stack.mallocInt(4);
            for (Value value : values) copy(value, floats, integers);
        }
        previousActive = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + morphUnit);
        previousMorphs = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + dataUnit);
        previousData = GL11.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER);
        GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, instances);
    }

    private void copy(Value value, java.nio.FloatBuffer floats, java.nio.IntBuffer integers) {
        long numbers = MemoryUtil.memAddress(floats), whole = MemoryUtil.memAddress(integers);
        switch (value.type) {
            case GL11.GL_FLOAT, GL20.GL_FLOAT_VEC2, GL20.GL_FLOAT_VEC3, GL20.GL_FLOAT_VEC4, GL20.GL_FLOAT_MAT2, GL20.GL_FLOAT_MAT3, GL20.GL_FLOAT_MAT4 ->
                    GL20.nglGetUniformfv(original, value.from, numbers);
            case GL11.GL_UNSIGNED_INT, GL30.GL_UNSIGNED_INT_VEC2, GL30.GL_UNSIGNED_INT_VEC3, GL30.GL_UNSIGNED_INT_VEC4 ->
                    GL30.nglGetUniformuiv(original, value.from, whole);
            default -> GL20.nglGetUniformiv(original, value.from, whole);
        }
        switch (value.type) {
            case GL11.GL_FLOAT -> GL20.nglUniform1fv(value.to, 1, numbers);
            case GL20.GL_FLOAT_VEC2 -> GL20.nglUniform2fv(value.to, 1, numbers);
            case GL20.GL_FLOAT_VEC3 -> GL20.nglUniform3fv(value.to, 1, numbers);
            case GL20.GL_FLOAT_VEC4 -> GL20.nglUniform4fv(value.to, 1, numbers);
            case GL20.GL_FLOAT_MAT2 -> GL20.nglUniformMatrix2fv(value.to, 1, false, numbers);
            case GL20.GL_FLOAT_MAT3 -> GL20.nglUniformMatrix3fv(value.to, 1, false, numbers);
            case GL20.GL_FLOAT_MAT4 -> GL20.nglUniformMatrix4fv(value.to, 1, false, numbers);
            case GL11.GL_UNSIGNED_INT -> GL30.nglUniform1uiv(value.to, 1, whole);
            case GL30.GL_UNSIGNED_INT_VEC2 -> GL30.nglUniform2uiv(value.to, 1, whole);
            case GL30.GL_UNSIGNED_INT_VEC3 -> GL30.nglUniform3uiv(value.to, 1, whole);
            case GL30.GL_UNSIGNED_INT_VEC4 -> GL30.nglUniform4uiv(value.to, 1, whole);
            case GL20.GL_INT_VEC2, GL20.GL_BOOL_VEC2 -> GL20.nglUniform2iv(value.to, 1, whole);
            case GL20.GL_INT_VEC3, GL20.GL_BOOL_VEC3 -> GL20.nglUniform3iv(value.to, 1, whole);
            case GL20.GL_INT_VEC4, GL20.GL_BOOL_VEC4 -> GL20.nglUniform4iv(value.to, 1, whole);
            default -> GL20.nglUniform1iv(value.to, 1, whole);
        }
    }

    void select(GltfPrimitive mesh, int firstTexel, int poses) {
        GL20.glUniform1i(instanceBase, firstTexel);
        GL20.glUniform1i(poseBase, poses);
        GL20.glUniform1i(skinMode, mesh.skinMode());
        GL20.glUniform1i(morphCount, mesh.morphTargetCount());
        GL20.glUniform1i(morphStride, mesh.morphStride());
        if (mesh.morphTargetCount() == 0) return;
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + morphUnit);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, mesh.morphTexture());
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + dataUnit);
    }

    int mode() {
        return patches ? GL40.GL_PATCHES : GL11.GL_TRIANGLES;
    }

    void end() {
        GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, previousData);
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + morphUnit);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, previousMorphs);
        GL13.glActiveTexture(previousActive);
        GlStateManager._glUseProgram(original);
    }

    static void clear() {
        for (GltfPackProgram each : PROGRAMS.values()) {
            GL20.glDeleteProgram(each.program);
            GL20.glDeleteShader(each.vertexShader);
        }
        PROGRAMS.clear();
        unavailable = false;
    }
}
