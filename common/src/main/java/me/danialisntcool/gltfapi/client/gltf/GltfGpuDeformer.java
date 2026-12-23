package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.platform.PackLayout;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.logging.LogUtils;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import org.lwjgl.opengl.*;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

final class GltfGpuDeformer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int STORAGE = GL43.GL_SHADER_STORAGE_BUFFER;
    private static int program;
    private static int skin, morphs, triangles, stride, morphStride, surfaceStride;
    private static long maxBlock;
    private static boolean unavailable;

    private GltfGpuDeformer() {}

    static boolean eligible(GltfPrimitive primitive) {
        return primitive.deforms() && (!primitive.material().blends(false) || GltfShaderPackCompat.isRenderingShadowPass())
                && (primitive.morphTargetCount() == 0 || primitive.morphTexture() != 0)
                && available();
    }

    static boolean available() {
        return GltfClientConfig.GPU_DEFORMATION.get() && !unavailable && GL.getCapabilities().OpenGL43
                && ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN;
    }

    static boolean update(GltfModel model, GltfRenderState state, GltfPrimitive primitive, GltfGpuBuffer output) {
        int bytes = output.format().getVertexSize();
        if (output.format() != DefaultVertexFormat.NEW_ENTITY && !PackLayout.matches(output.format()))
            return false;
        try {
            GltfGpuBuffer input = primitive.vertexBuffer();
            if (!initialize() || input.storageBytes() > maxBlock || output.storageBytes() > maxBlock
                    || input.format().getVertexSize() != (primitive.skinMode() == 1 ? 68 : 36)
                    || (bytes != 36 && bytes != 56)) return false;
            dispatch(model, state, primitive, input, output.vertexId(), bytes);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            disable(failure);
            return false;
        }
    }

    static boolean initialize() {
        if (program != 0) return true;
        if (unavailable || !GL.getCapabilities().OpenGL43) return false;
        int shader = GL20.glCreateShader(GL43.GL_COMPUTE_SHADER);
        try {
            String source = source("core/gltf_deform.comp").replace("#moj_import <gltf_renderer_api:gltf_pose.glsl>",
                    source("include/gltf_pose.glsl"));
            GL20.glShaderSource(shader, source);
            GL20.glCompileShader(shader);
            if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == 0)
                throw new IOException(GL20.glGetShaderInfoLog(shader));
            program = GL20.glCreateProgram();
            GL20.glAttachShader(program, shader);
            GL20.glLinkProgram(program);
            if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0)
                throw new IOException(GL20.glGetProgramInfoLog(program));
            skin = uniform("HasSkin");
            morphs = uniform("MorphCount");
            triangles = uniform("TriangleCount");
            stride = uniform("OutputStride");
            morphStride = uniform("MorphStride");
            surfaceStride = uniform("SurfaceStride");
            GL41.glProgramUniform1i(program, uniform("Sampler8"), 8);
            GL41.glProgramUniform1i(program, uniform("Sampler9"), 9);
            maxBlock = GL32.glGetInteger64(GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE);
            return true;
        } catch (IOException | RuntimeException | LinkageError failure) {
            disable(failure);
            return false;
        } finally {
            GL20.glDeleteShader(shader);
        }
    }

    private static int uniform(String name) throws IOException {
        int location = GL20.glGetUniformLocation(program, name);
        if (location < 0) throw new IOException("Missing deformation uniform " + name);
        return location;
    }

    private static String source(String file) throws IOException {
        try (var in = GltfGpuDeformer.class.getResourceAsStream("/assets/gltf_renderer_api/shaders/" + file)) {
            if (in == null) throw new IOException("Missing " + file);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    static void dispatch(GltfModel model, GltfRenderState state, GltfPrimitive primitive, GltfGpuBuffer input,
                         int output, int bytes) {
        int previous = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int generic = GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING);
        Binding vertices = Binding.capture(0), indices = Binding.capture(1), destination = Binding.capture(2),
                surface = Binding.capture(3);
        boolean authored = bytes == 56 && GltfShaderStreamWriter.usesAuthoredTangents(primitive, primitive.baseGeometry());
        int pose = GltfPoseBuffer.upload(model, state, primitive);
        GL13.glActiveTexture(GL13.GL_TEXTURE8);
        int oldPalette = GL11.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER);
        GL13.glActiveTexture(GL13.GL_TEXTURE9);
        int oldMorph = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, primitive.morphTexture());
            GL13.glActiveTexture(GL13.GL_TEXTURE8);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, pose);
            GL20.glUseProgram(program);
            GL30.glBindBufferBase(STORAGE, 0, input.vertexId());
            GL30.glBindBufferBase(STORAGE, 1, input.indexId());
            GL30.glBindBufferBase(STORAGE, 2, output);
            GL30.glBindBufferBase(STORAGE, 3, authored ? input.surfaceId() : input.vertexId());
            GL20.glUniform1i(morphStride, primitive.morphStride());
            GL20.glUniform1i(surfaceStride, authored ? input.surfaceStride() / 4 : 0);
            int count = primitive.indices().length / 3;
            GL20.glUniform1i(skin, primitive.skinMode());
            GL20.glUniform1i(morphs, primitive.morphTargetCount());
            GL20.glUniform1i(stride, bytes / 4);
            GL20.glUniform1i(triangles, count);
            GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
            GL43.glDispatchCompute((count + 63) / 64, 1, 1);
            GL42.glMemoryBarrier(GL42.GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT);
        } finally {
            GL20.glUseProgram(previous);
            vertices.restore(0);
            indices.restore(1);
            destination.restore(2);
            surface.restore(3);
            GL15.glBindBuffer(STORAGE, generic);
            GL13.glActiveTexture(GL13.GL_TEXTURE8);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, oldPalette);
            GL13.glActiveTexture(GL13.GL_TEXTURE9);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, oldMorph);
            GL13.glActiveTexture(active);
            GltfInstanceBuffer.submitted(pose);
        }
    }

    private record Binding(int id, long start, long size) {
        static Binding capture(int index) {
            int id = GL30.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, index);
            if (id == 0) return new Binding(0, 0, 0);
            return new Binding(id, GL32.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_START, index),
                    GL32.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, index));
        }

        void restore(int index) {
            if (size > 0) GL30.glBindBufferRange(STORAGE, index, id, start, size);
            else GL30.glBindBufferBase(STORAGE, index, id);
        }
    }

    private static void disable(Throwable failure) {
        clear();
        unavailable = true;
        LOGGER.warn("GPU deformation unavailable, using CPU geometry until resource reload", failure);
    }

    static void clear() {
        if (program != 0) GL20.glDeleteProgram(program);
        program = 0;
        unavailable = false;
    }
}
