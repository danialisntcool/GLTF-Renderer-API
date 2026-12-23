package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.render.GltfVertexFormats;
import me.danialisntcool.gltfapi.client.platform.Platform;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL13;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

final class GltfGpuBuffer implements AutoCloseable {
    private static final String[] SAMPLERS = {
            "Sampler0", "Sampler1", "Sampler2", "Sampler3", "Sampler4", "Sampler5",
            "Sampler6", "Sampler7", "Sampler8", "Sampler9", "Sampler10", "Sampler11"
    };
    private static final int JOINT_ATTRIBUTE = GltfVertexFormats.EXTENDED_MODEL.getElementAttributeNames().indexOf("Joints");
    static final int TANGENT_ATTRIBUTE = GltfVertexFormats.EXTENDED_MODEL.getElementAttributeNames().indexOf("Tangent");
    static final int ADDITIONAL_UV_ATTRIBUTE = GltfVertexFormats.EXTENDED_MODEL.getElementAttributeNames().indexOf("AdditionalUv");
    private final VertexFormat format;
    private int surfaceBufferId = -1;
    private int surfaceStride;
    private int vertexBufferId = -1;
    private int indexBufferId = -1;
    private int arrayObjectId = -1;
    private int indexCount;
    private long storageBytes;
    private GltfPersistentStream persistent;
    private boolean persistentActive;

    GltfGpuBuffer(VertexFormat format, ByteBuffer vertices, int[] indices) {
        this.format = format;
        try {
            upload(vertices, indices);
        } catch (RuntimeException | LinkageError exception) {
            close();
            throw exception;
        }
    }

    GltfGpuBuffer(VertexFormat format) {
        this.format = format;
    }

    long storageBytes() {
        return storageBytes + (persistent == null ? 0 : persistent.storageBytes());
    }

    int vertexId() { return vertexBufferId; }
    int indexId() { return indexBufferId; }
    int surfaceId() { return surfaceBufferId; }
    int surfaceStride() { return surfaceStride; }

    void attachSurface(ByteBuffer data, boolean tangents, int uvSets) {
        RenderSystem.assertOnRenderThreadOrInit();
        int previousVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int previousBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try {
            surfaceStride = GltfPrimitive.surfaceStride(tangents, uvSets);
            surfaceBufferId = GlStateManager._glGenBuffers();
            GlStateManager._glBindVertexArray(arrayObjectId);
            GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, surfaceBufferId);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, data, GL15.GL_STATIC_DRAW);
            if (tangents) {
                GlStateManager._enableVertexAttribArray(TANGENT_ATTRIBUTE);
                GlStateManager._vertexAttribPointer(TANGENT_ATTRIBUTE, 4, GL11.GL_SHORT, true, surfaceStride, 0);
            }
            if (uvSets > 0) {
                GlStateManager._enableVertexAttribArray(ADDITIONAL_UV_ATTRIBUTE);
                GlStateManager._vertexAttribPointer(ADDITIONAL_UV_ATTRIBUTE, uvSets * 2, GL11.GL_FLOAT, false,
                        surfaceStride, tangents ? 8 : 0);
            }
            storageBytes += data.remaining();
            GltfRenderMetrics.upload(data.remaining());
        } finally {
            GlStateManager._glBindVertexArray(previousVao);
            GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, previousBuffer);
            BufferUploader.invalidate();
        }
    }

    static final int JOINT_BYTES = 16;

    void attachPackJoints(ByteBuffer data) {
        RenderSystem.assertOnRenderThreadOrInit();
        int previousVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int previousBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try {
            surfaceBufferId = GlStateManager._glGenBuffers();
            GlStateManager._glBindVertexArray(arrayObjectId);
            GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, surfaceBufferId);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, data, GL15.GL_STATIC_DRAW);
            GlStateManager._enableVertexAttribArray(GltfPackProgram.JOINTS);
            GlStateManager._vertexAttribPointer(GltfPackProgram.JOINTS, 4, GL11.GL_UNSIGNED_BYTE, false, JOINT_BYTES, 0);
            GlStateManager._enableVertexAttribArray(GltfPackProgram.WEIGHTS);
            GlStateManager._vertexAttribPointer(GltfPackProgram.WEIGHTS, 4, GL11.GL_UNSIGNED_SHORT, true, JOINT_BYTES, 4);
            GlStateManager._enableVertexAttribArray(GltfPackProgram.VERTEX);
            GlStateManager._vertexAttribIPointer(GltfPackProgram.VERTEX, 1, GL11.GL_INT, JOINT_BYTES, 12);
            storageBytes += data.remaining();
            GltfRenderMetrics.upload(data.remaining());
        } finally {
            GlStateManager._glBindVertexArray(previousVao);
            GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, previousBuffer);
            BufferUploader.invalidate();
        }
    }

    void drawCopies(int mode, int copies, GltfShaderPackCompat.EntityState ids) {
        if (lighting[2] >= 0 && ids != null) {
            GL30.glVertexAttribI4i(lighting[2], ids.entity() & 65535, ids.blockEntity() & 65535, ids.item() & 65535, 1);
        }
        int previousVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int timing = GltfGpuTiming.begin();
        try {
            GlStateManager._glBindVertexArray(arrayObjectId);
            GL31.glDrawElementsInstanced(mode, indexCount, GL11.GL_UNSIGNED_INT, 0L, copies);
            GltfRenderMetrics.draw(copies);
            GltfRenderMetrics.triangles(indexCount / 3L * copies);
        } finally {
            GltfGpuTiming.end(timing);
            GlStateManager._glBindVertexArray(previousVao);
            BufferUploader.invalidate();
        }
    }

    void attachJoints() {
        RenderSystem.assertOnRenderThreadOrInit();
        int previousVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int previousBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try {
            GlStateManager._glBindVertexArray(arrayObjectId);
            GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, vertexBufferId);
            GlStateManager._enableVertexAttribArray(JOINT_ATTRIBUTE);
            GlStateManager._vertexAttribPointer(JOINT_ATTRIBUTE, 1, GL11.GL_UNSIGNED_BYTE, false, format.getVertexSize(), format.getVertexSize() - 1);
        } finally {
            GlStateManager._glBindVertexArray(previousVao);
            GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, previousBuffer);
            BufferUploader.invalidate();
        }
    }

    VertexFormat format() {
        return format;
    }

    private static final String[] LIGHTING = {"UV1", "UV2", "iris_Entity"};
    private final int[] lighting = {-1, -1, -1};

    void constantLighting() {
        int previousVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        GlStateManager._glBindVertexArray(arrayObjectId);
        for (int index = 0; index < LIGHTING.length; index++) {
            lighting[index] = format.getElementAttributeNames().indexOf(LIGHTING[index]);
            if (lighting[index] >= 0) GlStateManager._disableVertexAttribArray(lighting[index]);
        }
        GlStateManager._glBindVertexArray(previousVao);
        BufferUploader.invalidate();
    }

    void drawWithLighting(Matrix4f modelView, Matrix4f projection, ShaderInstance shader, int light, int overlay,
                          GltfShaderPackCompat.EntityState ids) {
        GL30.glVertexAttribI4i(lighting[0], overlay & 65535, overlay >>> 16 & 65535, 0, 1);
        GL30.glVertexAttribI4i(lighting[1], light & 65535, light >>> 16 & 65535, 0, 1);
        if (lighting[2] >= 0 && ids != null) {
            GL30.glVertexAttribI4i(lighting[2], ids.entity() & 65535, ids.blockEntity() & 65535, ids.item() & 65535, 1);
        }
        drawWithShader(modelView, projection, shader);
    }

    GltfGpuBuffer copy() {
        RenderSystem.assertOnRenderThreadOrInit();
        GltfGpuBuffer result = new GltfGpuBuffer(format);
        int previousVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int previousBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        int read = GL11.glGetInteger(GL31.GL_COPY_READ_BUFFER), write = GL11.glGetInteger(GL31.GL_COPY_WRITE_BUFFER);
        long indexBytes = (long) indexCount * Integer.BYTES, vertexBytes = storageBytes - indexBytes;
        try {
            result.arrayObjectId = GlStateManager._glGenVertexArrays();
            result.vertexBufferId = GlStateManager._glGenBuffers();
            result.indexBufferId = GlStateManager._glGenBuffers();
            GlStateManager._glBindVertexArray(result.arrayObjectId);
            GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, result.vertexBufferId);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, vertexBytes, GL15.GL_DYNAMIC_DRAW);
            format.setupBufferState();
            GlStateManager._glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, result.indexBufferId);
            GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indexBytes, GL15.GL_STATIC_DRAW);
            copyBuffer(vertexBufferId, result.vertexBufferId, vertexBytes);
            copyBuffer(indexBufferId, result.indexBufferId, indexBytes);
            result.indexCount = indexCount;
            result.storageBytes = storageBytes;
            return result;
        } finally {
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, read);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, write);
            GlStateManager._glBindVertexArray(previousVao);
            GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, previousBuffer);
            BufferUploader.invalidate();
        }
    }

    private static void copyBuffer(int source, int target, long bytes) {
        GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, source);
        GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, target);
        GL31.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 0, 0, bytes);
    }

    void stream(ByteBuffer vertices, java.nio.IntBuffer indices) {
        RenderSystem.assertOnRenderThreadOrInit();
        persistentActive = false;
        if (GltfPersistentStream.supported()) {
            try {
                if (persistent == null) persistent = new GltfPersistentStream(format);
                if (persistent.upload(vertices, indices)) {
                    persistentActive = true;
                    indexCount = indices.remaining();
                    return;
                }
            } catch (RuntimeException | LinkageError exception) {
                failPersistent(exception);
            }
        } else if (persistent != null) { persistent.close(); persistent = null; }
        int previousVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int previousBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try {
            if (isInvalid()) {
                arrayObjectId = GlStateManager._glGenVertexArrays();
                vertexBufferId = GlStateManager._glGenBuffers();
                indexBufferId = GlStateManager._glGenBuffers();
            } else {
                GltfRenderMetrics.reuse();
            }
            GlStateManager._glBindVertexArray(arrayObjectId);
            GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, vertexBufferId);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, vertices, GL15.GL_STREAM_DRAW);
            format.setupBufferState();
            GlStateManager._glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indexBufferId);
            GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indices, GL15.GL_STREAM_DRAW);
            indexCount = indices.remaining();
            storageBytes = vertices.remaining() + (long) indexCount * Integer.BYTES;
            GltfRenderMetrics.upload(storageBytes);
        } finally {
            GlStateManager._glBindVertexArray(previousVao);
            GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, previousBuffer);
            BufferUploader.invalidate();
        }
    }

    void updateIndices(int[] indices) {
        RenderSystem.assertOnRenderThreadOrInit();
        int previousVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        ByteBuffer indexData = indexData(indices);
        try {
            GlStateManager._glBindVertexArray(arrayObjectId);
            GlStateManager._glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indexBufferId);
            GlStateManager._glBufferData(34963, indexData, 35048);
        } finally {
            MemoryUtil.memFree(indexData);
            GlStateManager._glBindVertexArray(previousVao);
            BufferUploader.invalidate();
        }
        indexCount = indices.length;
    }

    void drawWithShader(Matrix4f modelView, Matrix4f projection, ShaderInstance shader) {
        drawWithShader(modelView, projection, shader, 1, 0);
    }

    static void bindState(Matrix4f modelView, Matrix4f projection, ShaderInstance shader) {
        if (!(shader instanceof GltfModelShader) || !GltfModelShader.direct()) {
            GltfModelShader.forgetTextures();
            for (int unit = 0; unit < SAMPLERS.length; unit++) {
                shader.setSampler(SAMPLERS[unit], RenderSystem.getShaderTexture(unit));
            }
        }
        if (shader.MODEL_VIEW_MATRIX != null) {
            shader.MODEL_VIEW_MATRIX.set(modelView);
        }
        if (shader.PROJECTION_MATRIX != null) {
            shader.PROJECTION_MATRIX.set(projection);
        }
        var inverseView = shader.getUniform("IViewRotMat");
        if (inverseView != null) inverseView.set(Platform.inverseView());
        if (shader.COLOR_MODULATOR != null) {
            shader.COLOR_MODULATOR.set(RenderSystem.getShaderColor());
        }
        if (shader.GLINT_ALPHA != null) {
            shader.GLINT_ALPHA.set(RenderSystem.getShaderGlintAlpha());
        }
        if (shader.FOG_START != null) {
            shader.FOG_START.set(RenderSystem.getShaderFogStart());
        }
        if (shader.FOG_END != null) {
            shader.FOG_END.set(RenderSystem.getShaderFogEnd());
        }
        if (shader.FOG_COLOR != null) {
            shader.FOG_COLOR.set(RenderSystem.getShaderFogColor());
        }
        if (shader.FOG_SHAPE != null) {
            shader.FOG_SHAPE.set(RenderSystem.getShaderFogShape().getIndex());
        }
        if (shader.TEXTURE_MATRIX != null) {
            shader.TEXTURE_MATRIX.set(RenderSystem.getTextureMatrix());
        }
        if (shader.GAME_TIME != null) {
            shader.GAME_TIME.set(RenderSystem.getShaderGameTime());
        }
        if (shader.SCREEN_SIZE != null) {
            shader.SCREEN_SIZE.set(Minecraft.getInstance().getWindow().getWidth(),
                    Minecraft.getInstance().getWindow().getHeight());
        }
        RenderSystem.setupShaderLights(shader);
    }

    void drawWithShader(Matrix4f modelView, Matrix4f projection, ShaderInstance shader,
                        int instances, int instanceTexture) {
        try {
            drawInstances(modelView, projection, shader, instances, instanceTexture);
        } finally {
            if (instanceTexture != 0) GltfInstanceBuffer.submitted(instanceTexture);
        }
    }

    void drawInstances(Matrix4f modelView, Matrix4f projection, ShaderInstance shader,
                       int instances, int instanceTexture) {
        bindState(modelView, projection, shader);
        int previousVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int timing = GltfGpuTiming.begin();
        try {
            shader.apply();
            GlStateManager._glBindVertexArray(persistentActive ? persistent.vertexArray() : arrayObjectId);
            if (instanceTexture != 0) {
                GltfNativeState.beforeBufferBind();
                GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, instanceTexture);
                GL31.glDrawElementsInstanced(GL11.GL_TRIANGLES, indexCount, GL11.GL_UNSIGNED_INT, 0L, instances);
            } else {
                GlStateManager._drawElements(4, indexCount, 5125, 0L);
            }
            GltfRenderMetrics.draw(instances);
            GltfRenderMetrics.triangles(indexCount / 3L * instances);
        } finally {
            try {
                if (persistentActive) {
                    try { persistent.submitted(); }
                    catch (RuntimeException | LinkageError exception) { failPersistent(exception); }
                }
            } finally {
                GltfGpuTiming.end(timing);
                shader.clear();
                GlStateManager._glBindVertexArray(previousVao);
                BufferUploader.invalidate();
            }
        }
    }

    boolean isInvalid() {
        return arrayObjectId < 0 && !persistentActive;
    }

    private void failPersistent(Throwable exception) {
        persistentActive = false;
        if (persistent != null) { persistent.close(); persistent = null; }
        GltfPersistentStream.disable(exception);
    }

    @Override
    public void close() {
        if (persistent != null) { persistent.close(); persistent = null; }
        persistentActive = false;
        if (vertexBufferId >= 0) {
            GlStateManager._glDeleteBuffers(vertexBufferId);
            vertexBufferId = -1;
        }
        if (indexBufferId >= 0) {
            GlStateManager._glDeleteBuffers(indexBufferId);
            indexBufferId = -1;
        }
        if (surfaceBufferId >= 0) {
            GlStateManager._glDeleteBuffers(surfaceBufferId);
            surfaceBufferId = -1;
            surfaceStride = 0;
        }
        if (arrayObjectId >= 0) {
            GlStateManager._glDeleteVertexArrays(arrayObjectId);
            arrayObjectId = -1;
        }
        storageBytes = 0;
        indexCount = 0;
    }

    private void upload(ByteBuffer vertices, int[] indices) {
        RenderSystem.assertOnRenderThreadOrInit();
        int previousVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int previousBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try {
            arrayObjectId = GlStateManager._glGenVertexArrays();
            vertexBufferId = GlStateManager._glGenBuffers();
            indexBufferId = GlStateManager._glGenBuffers();
            GlStateManager._glBindVertexArray(arrayObjectId);
            GlStateManager._glBindBuffer(34962, vertexBufferId);
            GlStateManager._glBufferData(34962, vertices, 35044);
            format.setupBufferState();
            GlStateManager._glBindBuffer(34963, indexBufferId);
            ByteBuffer indexData = indexData(indices);
            try {
                GlStateManager._glBufferData(34963, indexData, 35044);
            } finally {
                MemoryUtil.memFree(indexData);
            }
            indexCount = indices.length;
            storageBytes = vertices.remaining() + (long) indexCount * Integer.BYTES;
            GltfRenderMetrics.upload(storageBytes);
        } finally {
            GlStateManager._glBindVertexArray(previousVao);
            GlStateManager._glBindBuffer(34962, previousBuffer);
            BufferUploader.invalidate();
        }
    }

    private ByteBuffer indexData(int[] indices) {
        ByteBuffer data = MemoryUtil.memAlloc(indices.length * Integer.BYTES).order(ByteOrder.nativeOrder());
        data.asIntBuffer().put(indices);
        return data.position(0).limit(indices.length * Integer.BYTES);
    }
}
