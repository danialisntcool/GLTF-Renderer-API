package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.platform.Vertices;
import me.danialisntcool.gltfapi.client.platform.MeshWriter;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import me.danialisntcool.gltfapi.GltfRendererApi;
import me.danialisntcool.gltfapi.api.client.GltfMaterialRenderers;
import me.danialisntcool.gltfapi.api.client.GltfRenderMode;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ArrayDeque;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import org.lwjgl.system.MemoryUtil;
import me.danialisntcool.gltfapi.generated.ModMetadata;

public final class GltfCompatibleBatch implements AutoCloseable {
    // Above this size one draw from a cached GPU buffer beats copying the mesh into a shared stream.
    private static final int LARGE_MESH = 384;
    private static final Map<VertexFormat, ArrayDeque<GeometryGroup>> FREE = new LinkedHashMap<>();
    private static final int MAX_RETAINED_GROUPS = 256;
    private static int retainedGroups;
    private static long retainedBytes;
    private final boolean shadowPass;
    private final Map<RenderType, GeometryGroup> groups = new LinkedHashMap<>();
    private final List<TransparentCall> transparent = new ArrayList<>();
    private final GltfNodeCuller culler = new GltfNodeCuller();

    public GltfCompatibleBatch(boolean shadowPass) {
        this.shadowPass = shadowPass;
    }

    public void add(GltfModel model, Matrix4f pose, Matrix3f normal, MultiBufferSource buffers,
                    int packedLight, int packedOverlay, me.danialisntcool.gltfapi.api.client.GltfRenderOptions options) {
        add(model, pose, normal, buffers, packedLight, packedOverlay, options, GltfRenderMode.AUTO);
    }

    public void add(GltfModel model, Matrix4f pose, Matrix3f normal,
                    MultiBufferSource buffers, int packedLight, int packedOverlay,
                    me.danialisntcool.gltfapi.api.client.GltfRenderOptions options, GltfRenderMode mode) {
        submit(model, pose, normal, buffers, packedLight, packedOverlay, options, mode);
    }

    public boolean submit(GltfModel model, Matrix4f pose, Matrix3f normal,
                          MultiBufferSource buffers, int packedLight, int packedOverlay,
                          me.danialisntcool.gltfapi.api.client.GltfRenderOptions options, GltfRenderMode mode) {
        boolean pbr = GltfRenderer.usesBufferedPbr(mode);
        boolean custom = GltfMaterialRenderers.find(model.location()) != null;
        boolean shaderGeometryCache = !pbr && (shadowPass || GltfShaderPackCompat.isShaderPackInUse())
                && me.danialisntcool.gltfapi.client.GltfClientConfig.SHADER_GEOMETRY_CACHE.get();
        GltfRenderState state = model.renderState(options);
        if (!GltfRenderer.drawsUndithered(options)) return false;
        Matrix4f view = culler.modelView(pose);
        var coverage = shadowPass ? GltfNodeCuller.Coverage.INSIDE : culler.begin(model, state, view);
        if (coverage == GltfNodeCuller.Coverage.OUTSIDE) return false;
        boolean partial = coverage == GltfNodeCuller.Coverage.PARTIAL;
        boolean scene = pbr && !shadowPass && model.hasTransmission(options) && GltfTransmission.usesScene();
        var streaming = !shadowPass ? GltfModelManager.getInstance().streaming() : null;
        boolean gui = streaming != null && GltfRenderer.drawsGui();
        boolean joined = shaderGeometryCache && !custom && (GltfGpuDeformer.available() || GltfPackProgram.available());
        int tint = joined && GltfPackProgram.available() ? model.copyTint(options) : 0;
        List<GltfPrimitive> parts = !joined ? model.primitives(options) : tint == 0 ? model.parts(options, state) : model.untintedParts(options, state);
        if (tint != 0 && !parts.stream().allMatch(part -> GltfPackBatch.accepts(part) && !GltfShaderMaterialTextures.bakesTint(part.material()))) {
            tint = 0;
            parts = model.parts(options, state);
        }
        for (GltfPrimitive primitive : parts) {
            if (!model.visible(primitive, state)) {
                continue;
            }
            if (streaming != null) streaming.request(model, state, primitive, view, gui);
            Matrix4f nodeTransform = GltfModel.place(primitive, state);
            if (scene && !custom && GltfTransmission.deferrable(model, primitive)) {
                for (Matrix4f instance : primitive.instances()) {
                    Matrix4f local = new Matrix4f(nodeTransform).mul(instance);
                    if (partial && !culler.visible(model, state, primitive, local)) continue;
                    boolean mirrored = model.mirrored(primitive, state, local);
                    GltfTransmission.add(model, state, primitive, view, new Matrix4f(view).mul(local),
                            packedLight, packedOverlay, mirrored, 0);
                }
                continue;
            }
            if (custom || primitive.material().blends(scene) && !shadowPass) {
                for (Matrix4f instance : primitive.instances()) {
                    Matrix4f local = new Matrix4f(nodeTransform).mul(instance);
                    if (partial && !culler.visible(model, state, primitive, local)) continue;
                    float distance = GltfRenderer.primitiveDistanceSquared(model, state, primitive, local, view);
                    if (pbr && !custom && GltfBlendQueue.defer(model, state, primitive, view, local,
                            packedLight, packedOverlay, 0, distance)) continue;
                    transparent.add(new TransparentCall(model, state, primitive, local, new Matrix4f(pose),
                            new Matrix3f(normal), buffers, packedLight, packedOverlay, distance, pbr));
                }
                continue;
            }
            GeometryGroup group = null;
            Matrix4f base = new Matrix4f(pose).mul(nodeTransform);
            boolean mirroredNode = model.mirrored(primitive, state, nodeTransform);
            for (Matrix4f instance : primitive.instances()) {
                if (partial && !culler.visible(model, state, primitive, new Matrix4f(nodeTransform).mul(instance))) continue;
                if (group == null) {
                    RenderType type = pbr ? GltfBufferedPbrTypes.get(primitive)
                            : primitive.compatibleType(shadowPass);
                    group = groups.computeIfAbsent(type, ignored -> acquire(type.format()));
                }
                group.add(model, state, primitive, new Matrix4f(base).mul(instance),
                        packedLight, packedOverlay, pbr, shaderGeometryCache,
                        mirroredNode ^ GltfNativeBatch.flips(primitive, instance), tint);
            }
        }
        return true;
    }

    public void flush() {
        RenderSystem.assertOnRenderThread();
        try {
            for (Map.Entry<RenderType, GeometryGroup> entry : groups.entrySet()) {
                entry.getValue().draw(entry.getKey());
            }
            for (GeometryGroup group : groups.values()) release(group);
            groups.clear();
            GltfTransmission.flushImmediate();
            if (!transparent.isEmpty()) GltfSceneColor.refresh();
            transparent.sort(Comparator.comparingDouble(TransparentCall::distanceSquared).reversed());
            for (TransparentCall call : transparent) {
                drawBufferedCall(call);
            }
        } finally {
            close();
        }
    }

    @Override
    public void close() {
        for (GeometryGroup group : groups.values()) release(group);
        groups.clear();
        transparent.clear();
    }

    private static GeometryGroup acquire(VertexFormat format) {
        ArrayDeque<GeometryGroup> pool = FREE.get(format);
        GeometryGroup group = pool == null ? null : pool.pollFirst();
        if (group == null) return new GeometryGroup(format);
        retainedGroups--;
        retainedBytes -= group.geometry.retainedBytes();
        return group;
    }

    private static void release(GeometryGroup group) {
        group.reset();
        if (retainedGroups >= MAX_RETAINED_GROUPS ||
                retainedBytes + group.geometry.retainedBytes() > ModMetadata.STAGING_BYTES) {
            group.geometry.close();
            return;
        }
        FREE.computeIfAbsent(group.geometry.format, ignored -> new ArrayDeque<>()).addFirst(group);
        retainedGroups++;
        retainedBytes += group.geometry.retainedBytes();
    }

    static void clearCaches() {
        for (ArrayDeque<GeometryGroup> pool : FREE.values()) {
            for (GeometryGroup group : pool) group.geometry.close();
        }
        FREE.clear();
        retainedBytes = 0;
        retainedGroups = 0;
    }

    private void drawBufferedCall(TransparentCall call) {
        PoseStack poseStack = new PoseStack();
        poseStack.last().pose().set(call.pose());
        poseStack.last().normal().set(call.normal());
        GltfRenderer.renderBufferedPrimitive(call.model(), call.state(), call.primitive(), call.transform(),
                poseStack, call.buffers(), call.packedLight(), call.packedOverlay(), shadowPass, call.pbr());
    }

    private static final class GeometryGroup {
        private final Geometry geometry;
        private final List<GltfGpuBuffer> buffers = new ArrayList<>();
        private final List<CachedCall> cachedCalls = new ArrayList<>();
        private boolean streaming;
        private int smallCalls;

        private GeometryGroup(VertexFormat format) {
            geometry = new Geometry(format);
        }

        private void add(GltfModel model, GltfRenderState state, GltfPrimitive primitive,
                         Matrix4f transform, int packedLight, int packedOverlay, boolean pbr,
                         boolean shaderGeometryCache, boolean mirrored, int tint) {
            if (shaderGeometryCache && GltfPackBatch.accepts(primitive)) {
                cachedCalls.add(new CachedCall(model, state, primitive, transform, packedLight, packedOverlay, mirrored, tint));
                return;
            }
            if (shaderGeometryCache && GltfShaderGeometryCache.canCache(primitive)) {
                boolean large = primitive.indices().length >= LARGE_MESH;
                if (large || !streaming) {
                    cachedCalls.add(new CachedCall(model, state, primitive, transform, packedLight, packedOverlay, mirrored, 0));
                    if (!large && ++smallCalls > 32) streamCached();
                    return;
                }
            }
            if (smallCalls > 0) streamCached();
            addStreaming(primitive, GltfRenderer.deformedGeometry(model, state, primitive),
                    transform, packedLight, packedOverlay, pbr, mirrored);
        }

        private void streamCached() {
            streaming = true;
            for (CachedCall call : cachedCalls) {
                if (call.primitive.indices().length >= LARGE_MESH) continue;
                addStreaming(call.primitive, GltfRenderer.deformedGeometry(call.model, call.state, call.primitive),
                        call.transform, call.light, call.overlay, false, call.mirrored);
            }
            cachedCalls.removeIf(call -> call.primitive.indices().length < LARGE_MESH);
            smallCalls = 0;
        }

        private void addStreaming(GltfPrimitive primitive, GltfDeformedGeometry deformedGeometry,
                                  Matrix4f transform, int packedLight, int packedOverlay, boolean pbr,
                                  boolean mirrored) {
            boolean shaders = !pbr && (GltfShaderPackCompat.isShaderPackInUse() || GltfShaderPackCompat.isRenderingShadowPass());
            int requiredVertices = shaders ? primitive.indices().length : primitive.positions().length / 3;
            if (!geometry.canFit(requiredVertices)) {
                buffers.add(geometry.upload());
            }
            geometry.add(primitive, deformedGeometry, transform, packedLight, packedOverlay, pbr, mirrored);
        }

        private void draw(RenderType renderType) {
            if (!geometry.isEmpty()) {
                buffers.add(geometry.upload());
            }
            renderType.setupRenderState();
            try {
                ShaderInstance shader = RenderSystem.getShader();
                if (shader == null) {
                    throw new IllegalStateException("The active glTF compatibility RenderType has no shader | Support: "
                            + GltfRendererApi.SUPPORT_URL);
                }
                GltfPackProgram together = cachedCalls.isEmpty() ? null : GltfPackProgram.of(shader);
                for (CachedCall call : cachedCalls) {
                    if (together != null && GltfPackBatch.accepts(call.primitive)) GltfPackBatch.add(together, shader, call.model, call.state,
                            call.primitive, call.transform, call.light, call.overlay, call.mirrored, call.tint);
                    else if (call.tint == 0) GltfShaderGeometryCache.draw(call.model, call.state, call.primitive, call.transform,
                            call.light, call.overlay, shader, call.mirrored);
                    else drawTinted(call, shader);
                }
                if (together != null) GltfPackBatch.flush(together, shader);
                for (GltfGpuBuffer buffer : buffers) {
                    buffer.drawWithShader(RenderSystem.getModelViewMatrix(),
                            RenderSystem.getProjectionMatrix(), shader);
                }
            } finally {
                renderType.clearRenderState();
                reset();
            }
        }

        private static void drawTinted(CachedCall call, ShaderInstance shader) {
            float[] before = RenderSystem.getShaderColor().clone();
            float[] tint = new float[3];
            for (int channel = 0; channel < 3; channel++) {
                float root = (call.tint - 1 >> 16 - channel * 8 & 255) / 255F;
                tint[channel] = before[channel] * GltfMaterial.srgb(root * root);
            }
            RenderSystem.setShaderColor(tint[0], tint[1], tint[2], before[3]);
            try {
                GltfShaderGeometryCache.draw(call.model, call.state, call.primitive, call.transform, call.light, call.overlay, shader, call.mirrored);
            } finally {
                RenderSystem.setShaderColor(before[0], before[1], before[2], before[3]);
            }
        }

        private void reset() {
            cachedCalls.clear();
            streaming = false;
            smallCalls = 0;
            for (GltfGpuBuffer buffer : buffers) GltfGpuBufferPool.release(buffer.format(), buffer);
            buffers.clear();
            if (geometry.data != null) geometry.data.clear();
            geometry.actualFormat = null;
            geometry.indices.clear();
            geometry.vertexCount = 0;
        }
    }

    private static final class Geometry {
        private static final int MAX_VERTICES = 65_536;
        private static final MeshWriter WRITER = new MeshWriter(1536);
        private ByteBuffer data;
        private VertexFormat actualFormat;
        private final VertexFormat format;
        private final IntArrayList indices = new IntArrayList();
        private int vertexCount;
        private IntBuffer indexData;

        private Geometry(VertexFormat format) {
            this.format = format;
        }

        private void append(ByteBuffer source, VertexFormat layout) {
            if (actualFormat != null && actualFormat != layout)
                throw new IllegalStateException("Vertex layout changed within a glTF batch");
            actualFormat = layout;
            int needed = Math.addExact(data == null ? 0 : data.position(), source.remaining());
            if (data == null) data = MemoryUtil.memAlloc(Math.max(1024, needed));
            else if (data.capacity() < needed) {
                int size = (int) Math.max(needed, Math.min(ModMetadata.STAGING_BYTES, data.capacity() * 2L));
                data = MemoryUtil.memRealloc(data, size);
            }
            data.put(source);
        }

        private long retainedBytes() {
            return 256L + (data == null ? 0 : data.capacity()) + (long) indices.elements().length * Integer.BYTES
                    + (indexData == null ? 0L : (long) indexData.capacity() * Integer.BYTES);
        }

        private void close() {
            if (data != null) MemoryUtil.memFree(data);
            if (indexData != null) MemoryUtil.memFree(indexData);
            data = null;
            indexData = null;
        }

        private boolean canFit(int additionalVertices) {
            return vertexCount == 0 || vertexCount + additionalVertices <= MAX_VERTICES;
        }

        private boolean isEmpty() {
            return vertexCount == 0;
        }

        private void add(GltfPrimitive primitive, GltfDeformedGeometry geometry, Matrix4f transform,
                         int packedLight, int packedOverlay, boolean pbr, boolean mirrored) {
            int[] triangles = primitive.windingIndices(primitive.indices(), mirrored);
            Matrix3f normalTransform = new Matrix3f(transform).invert().transpose();
            float[] positions = geometry.positions();
            int baseVertex = vertexCount;
            boolean shaders = !pbr && (GltfShaderPackCompat.isShaderPackInUse() || GltfShaderPackCompat.isRenderingShadowPass());
            int sourceVertexCount = shaders ? primitive.indices().length : positions.length / 3;
            ByteBuffer packed = shaders
                    ? null : GltfStreamWriter.indexed(primitive, geometry, transform, normalTransform,
                    packedLight, packedOverlay, pbr);
            if (packed != null) {
                append(packed, format);
            } else if (!shaders) {
                for (int start = 0; start < sourceVertexCount; start += 16384) {
                    int count = Math.min(16384, sourceVertexCount - start);
                    append(GltfStreamWriter.indexedRange(primitive, geometry, transform, normalTransform,
                            packedLight, packedOverlay, pbr, start, count), format);
                }
            } else {
                BufferBuilder vertices = WRITER.begin(VertexFormat.Mode.TRIANGLES, format);
                try {
                    if (!GltfShaderStreamWriter.append(vertices, primitive, geometry, transform,
                            normalTransform, packedLight, packedOverlay, GltfShaderPackCompat.captureEntityState(), triangles, false, mirrored)) {
                        GltfMaterial material = primitive.material();
                        float[] normals = geometry.normals();
                        float[] colors = primitive.colors();
                        float[] uvs = primitive.compatibleUvs();
                        boolean baked = GltfShaderMaterialTextures.bakesTint(material);
                        float red = baked ? 1 : material.compatibleRed(), green = baked ? 1 : material.compatibleGreen();
                        float blue = baked ? 1 : material.compatibleBlue(), alpha = material.compatibleAlpha();
                        Vector3f position = new Vector3f();
                        Vector3f normal = new Vector3f();
                        for (int vertex = 0; vertex < sourceVertexCount; vertex++) {
                            int index = triangles[vertex];
                            int vectorOffset = index * 3;
                            int textureOffset = index * 2;
                            int colorOffset = index * 4;
                            transform.transformPosition(positions[vectorOffset], positions[vectorOffset + 1],
                                    positions[vectorOffset + 2], position);
                            normalTransform.transform(normals[vectorOffset], normals[vectorOffset + 1],
                                    normals[vectorOffset + 2], normal).normalize();
                            float u = uvs[textureOffset];
                            float v = uvs[textureOffset + 1];
                            Vertices.entity(vertices, position.x, position.y, position.z,
                                    GltfMaterial.srgb(colors[colorOffset] * red), GltfMaterial.srgb(colors[colorOffset + 1] * green),
                                    GltfMaterial.srgb(colors[colorOffset + 2] * blue), colors[colorOffset + 3] * alpha, u, v, packedOverlay,
                                    material.unlit() ? 15728880 : packedLight, normal.x, normal.y, normal.z);
                        }
                    }
                    var rendered = WRITER.end();
                    try {
                        append(rendered.vertices(), rendered.format());
                    } finally {
                        rendered.release();
                    }
                } finally {
                    WRITER.cancel();
                }
            }
            if (shaders) for (int vertex = 0; vertex < sourceVertexCount; vertex++) indices.add(baseVertex + vertex);
            else for (int index : triangles) indices.add(baseVertex + index);
            vertexCount += sourceVertexCount;
            GltfRenderMetrics.stream(sourceVertexCount, sourceVertexCount);
        }

        private GltfGpuBuffer upload() {
            GltfGpuBuffer buffer = GltfGpuBufferPool.acquire(actualFormat);
            if (indexData == null || indexData.capacity() < indices.size()) {
                if (indexData != null) MemoryUtil.memFree(indexData);
                indexData = MemoryUtil.memAllocInt(indices.size());
            }
            try {
                indexData.clear();
                indexData.put(indices.elements(), 0, indices.size()).flip();
                buffer.stream(data.flip(), indexData);
            } catch (RuntimeException | LinkageError exception) {
                buffer.close();
                throw exception;
            } finally {
                data.clear();
                actualFormat = null;
            }
            indices.clear();
            vertexCount = 0;
            return buffer;
        }
    }

    private record CachedCall(GltfModel model, GltfRenderState state, GltfPrimitive primitive, Matrix4f transform,
                              int light, int overlay, boolean mirrored, int tint) {
    }

    private record TransparentCall(GltfModel model, GltfRenderState state, GltfPrimitive primitive,
                                   Matrix4f transform, Matrix4f pose, Matrix3f normal,
                                   MultiBufferSource buffers, int packedLight, int packedOverlay,
                                   float distanceSquared, boolean pbr) {
    }
}
