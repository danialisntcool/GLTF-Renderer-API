package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.GlStateManager;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

final class GltfMaterialBaker {
    static final int COLOR = 0, NORMAL = 1, SPECULAR = 2;
    private static final int COUNT = 10;
    private static final int[] UV = new int[COUNT], ROTATION = new int[COUNT], INPUT = new int[COUNT];
    private static final int EMISSIVE = 4;
    private static int program, framebuffer, vao, kind, mask, factors, emission, specular, layers, base, rotation, lab, locationAlpha, tint;
    private static final int[] FLAGS = {GL11.GL_SCISSOR_TEST, GL11.GL_DEPTH_TEST, GL11.GL_CULL_FACE,
            GL11.GL_STENCIL_TEST, GL11.GL_DITHER, GL30.GL_RASTERIZER_DISCARD};

    private GltfMaterialBaker() {}

    static final class Sources {
        final GltfTextureInfo[] info;
        final AbstractTexture[] textures = new AbstractTexture[COUNT];
        final int[] width = {16, 16, 16}, height = {16, 16, 16};
        final GltfSampler sampler;
        int present;
        boolean emits = true;

        Sources(GltfMaterial material) {
            var ext = material.extensions();
            var color = material.baseColorTexture();
            sampler = color == null ? GltfSampler.DEFAULT : color.sampler();
            info = new GltfTextureInfo[]{color, material.metallicRoughnessTexture(), material.normalTexture(),
                    material.occlusionTexture(), material.emissiveTexture(), ext.texture(GltfMaterialExtensions.CLEARCOAT),
                    ext.texture(GltfMaterialExtensions.CLEARCOAT_ROUGHNESS), ext.texture(GltfMaterialExtensions.TRANSMISSION),
                    ext.texture(GltfMaterialExtensions.SPECULAR), ext.texture(GltfMaterialExtensions.SPECULAR_COLOR)};
            for (int i = 0; i < COUNT; i++) {
                var map = info[i];
                if (map == null) continue;
                if (i != 0 && map.textureCoordinate() != (color == null ? 0 : color.textureCoordinate())) {
                    GltfShaderMaterialTextures.warn("Shader map uses a different UV set, retaining its factor", null);
                    // Without its map the factor would light up the whole part.
                    if (i == EMISSIVE) emits = false;
                    continue;
                }
                if (i != 0 && color != null && (Math.abs(color.scaleX()) < 1e-6f || Math.abs(color.scaleY()) < 1e-6f)) continue;
                var texture = Minecraft.getInstance().getTextureManager().getTexture(map.texture());
                if (texture instanceof GltfUploadedTexture uploaded) uploaded.decode(false);
                texture.bind();
                int w = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
                int h = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
                if (w <= 0 || h <= 0) throw new IllegalArgumentException("Empty shader map " + map.texture());
                int target = i == 0 || i == 7 ? COLOR : i == 2 || i == 3 ? NORMAL : SPECULAR;
                width[target] = Math.max(width[target], w);
                height[target] = Math.max(height[target], h);
                if (i == EMISSIVE && material.glows()) {
                    width[COLOR] = Math.max(width[COLOR], w);
                    height[COLOR] = Math.max(height[COLOR], h);
                }
                textures[i] = texture;
                present |= 1 << i;
            }
        }

        long cost() {
            long total = 0;
            for (int i = 0; i < 3; i++) {
                int w = width[i], h = height[i];
                while (true) {
                    total += 4L * w * h;
                    if (!sampler.usesMipmaps() || w == 1 && h == 1) break;
                    w = Math.max(1, w / 2);
                    h = Math.max(1, h / 2);
                }
            }
            return total;
        }

        boolean reduceMaps() {
            int i = width[NORMAL] * height[NORMAL] >= width[SPECULAR] * height[SPECULAR] ? NORMAL : SPECULAR;
            if (width[i] <= 16 && height[i] <= 16) return false;
            width[i] = Math.max(16, width[i] / 2);
            height[i] = Math.max(16, height[i] / 2);
            return true;
        }
    }

    static void bake(Sources sources, GltfShaderMaterialTextures.Key key, int[] outputs, int dirty) {
        if (program == 0) initialize();
        int target = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int[] viewport = GltfSceneColor.readViewport();
        int flags = 0;
        for (int i = 0; i < FLAGS.length; i++) if (GL11.glIsEnabled(FLAGS[i])) flags |= 1 << i;
        boolean blend = GL30.glIsEnabledi(GL11.GL_BLEND, 0);
        try (var stack = MemoryStack.stackPush()) {
            var write = stack.malloc(4);
            GL30.glGetBooleani_v(GL11.GL_COLOR_WRITEMASK, 0, write);
            try {
                GL30.glDisablei(GL11.GL_BLEND, 0);
                GL30.glColorMaski(0, true, true, true, true);
                for (int flag : FLAGS) GL11.glDisable(flag);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
                GlStateManager._glBindVertexArray(vao);
                GlStateManager._glUseProgram(program);
                uniforms(sources, key);
                for (int i = 0; i < 3; i++) {
                    if ((dirty & 1 << i) == 0) continue;
                    GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                            GL11.GL_TEXTURE_2D, outputs[i], 0);
                    if (GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE)
                        throw new IllegalStateException("Incomplete glTF material framebuffer");
                    GL11.glViewport(0, 0, sources.width[i], sources.height[i]);
                    GL20.glUniform1i(kind, i);
                    GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                }
            } finally {
                GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, 0, 0);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target);
                GL11.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
                for (int i = 0; i < FLAGS.length; i++) if ((flags & 1 << i) != 0) GL11.glEnable(FLAGS[i]);
                if (blend) GL30.glEnablei(GL11.GL_BLEND, 0);
                GL30.glColorMaski(0, write.get(0) != 0, write.get(1) != 0, write.get(2) != 0, write.get(3) != 0);
            }
        }
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        for (int i = 0; i < 3; i++) {
            if ((dirty & 1 << i) == 0) continue;
            GlStateManager._bindTexture(outputs[i]);
            if (sources.sampler.usesMipmaps()) GltfUploadedTexture.generateMipmaps(sources.width[i], sources.height[i]);
            sources.sampler.apply(true);
        }
    }

    private static void uniforms(Sources sources, GltfShaderMaterialTextures.Key key) {
        GL20.glUniform1i(mask, sources.present);
        for (int i = 0; i < COUNT; i++) {
            GlStateManager._activeTexture(GL13.GL_TEXTURE0 + i);
            var texture = sources.textures[i];
            if (texture instanceof GltfUploadedTexture uploaded) uploaded.decode(false);
            GlStateManager._bindTexture(texture == null ? 0 : texture.getId());
            GL20.glUniform1i(INPUT[i], i);
            if (texture != null && i > 0) transform(UV[i], ROTATION[i], sources.info[i]);
        }
        transform(base, rotation, sources.info[0]);
        var ext = key.extensions();
        var spec = ext.specular();
        float strength = sources.emits ? ext.emissiveStrength() : 0;
        GL20.glUniform3f(tint, key.tintRed(), key.tintGreen(), key.tintBlue());
        GL20.glUniform4f(factors, key.roughness(), key.metal(), key.normalScale(), key.strength());
        GL20.glUniform4f(emission, key.red() * strength, key.green() * strength, key.blue() * strength, ext.dielectricReflectance());
        GL20.glUniform4f(specular, spec.red(), spec.green(), spec.blue(), spec.factor());
        GL20.glUniform4f(layers, ext.clearcoat().factor(), ext.clearcoat().roughness(), key.coverage(), key.cutoff());
        GL20.glUniform1f(locationAlpha, key.alpha());
        GL20.glUniform1i(lab, key.format() == GltfClientConfig.ShaderMaterialFormat.LAB_PBR ? 1 : 0);
    }

    private static void transform(int uv, int rot, GltfTextureInfo info) {
        if (info == null || uv == base && (Math.abs(info.scaleX()) < 1e-6f || Math.abs(info.scaleY()) < 1e-6f)) {
            GL20.glUniform4f(uv, 0, 0, 1, 1);
            GL20.glUniform2f(rot, 1, 0);
        } else {
            GL20.glUniform4f(uv, info.offsetX(), info.offsetY(), info.scaleX(), info.scaleY());
            GL20.glUniform2f(rot, (float) Math.cos(info.rotation()), (float) Math.sin(info.rotation()));
        }
    }

    private static void initialize() {
        int vs = 0, fs = 0;
        try (var in = GltfMaterialBaker.class.getResourceAsStream("/assets/gltf_renderer_api/shaders/material_bake.fsh")) {
            if (in == null) throw new IOException("Missing material_bake.fsh");
            vs = compile(GL20.GL_VERTEX_SHADER, """
                    #version 150
                    out vec2 uv;
                    void main() {
                        uv = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                        gl_Position = vec4(uv * 2.0 - 1.0, 0.0, 1.0);
                    }
                    """);
            fs = compile(GL20.GL_FRAGMENT_SHADER, new String(in.readAllBytes(), StandardCharsets.UTF_8));
            program = GL20.glCreateProgram();
            GL20.glAttachShader(program, vs);
            GL20.glAttachShader(program, fs);
            GL20.glLinkProgram(program);
            if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0)
                throw new IllegalStateException(GL20.glGetProgramInfoLog(program));
            kind = location("kind");
            mask = location("present");
            factors = location("factors");
            emission = location("emission");
            specular = location("specular");
            layers = location("layers");
            base = location("baseUv");
            rotation = location("baseRotation");
            locationAlpha = location("alpha");
            lab = location("lab");
            tint = location("tint");
            for (int i = 0; i < COUNT; i++) {
                INPUT[i] = location("source" + i);
                UV[i] = location("transforms[" + i + "]");
                ROTATION[i] = location("rotations[" + i + "]");
            }
            vao = GL30.glGenVertexArrays();
            framebuffer = GL30.glGenFramebuffers();
        } catch (IOException | RuntimeException | LinkageError error) {
            clear();
            throw new IllegalStateException("Could not prepare glTF material conversion", error);
        } finally {
            if (vs != 0) GL20.glDeleteShader(vs);
            if (fs != 0) GL20.glDeleteShader(fs);
        }
    }

    private static int location(String name) {
        return GL20.glGetUniformLocation(program, name);
    }

    private static int compile(int type, String source) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) != 0) return shader;
        String error = GL20.glGetShaderInfoLog(shader);
        GL20.glDeleteShader(shader);
        throw new IllegalStateException(error);
    }

    static void clear() {
        if (program != 0) GL20.glDeleteProgram(program);
        if (vao != 0) GL30.glDeleteVertexArrays(vao);
        if (framebuffer != 0) GL30.glDeleteFramebuffers(framebuffer);
        program = vao = framebuffer = 0;
    }
}
