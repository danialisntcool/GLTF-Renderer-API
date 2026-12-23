package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.platform.PackLayout;
import me.danialisntcool.gltfapi.client.platform.Vertices;
import me.danialisntcool.gltfapi.client.platform.MeshWriter;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import me.danialisntcool.gltfapi.generated.ModMetadata;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class GltfShaderGeometryCache {
    private static final long BUDGET = ModMetadata.GPU_STREAM_CACHE_BYTES / 2;
    private static final int MAX_POSES = 32;
    private static final Map<Key, Entry> CACHE = new LinkedHashMap<>(16, 0.75F, true);
    private static final Map<Key, List<Entry>> POSED = new LinkedHashMap<>(16, 0.75F, true);
    private static final MeshWriter STAGING = new MeshWriter(4096);
    private static long bytes;

    static long storageBytes() {
        return bytes;
    }

    private GltfShaderGeometryCache() {
    }

    static boolean canCache(GltfPrimitive primitive) {
        return (!primitive.deforms() || GltfGpuDeformer.eligible(primitive)) && fits(primitive);
    }

    static boolean fits(GltfPrimitive primitive) {
        return (long) primitive.indices().length * (DefaultVertexFormat.NEW_ENTITY.getVertexSize() + 36)
                <= Math.min(ModMetadata.STAGING_BYTES, BUDGET);
    }

    private static final class Entry {
        final GltfGpuBuffer buffer;
        Object pose;
        GltfPrimitive posed;
        boolean jointed;
        long frame;

        Entry(GltfGpuBuffer buffer) {
            this.buffer = buffer;
            buffer.constantLighting();
        }
    }

    static void draw(GltfModel model, GltfRenderState state, GltfPrimitive primitive, Matrix4f pose,
                     int light, int overlay, ShaderInstance shader) {
        draw(model, state, primitive, pose, light, overlay, shader, false);
    }

    static void draw(GltfModel model, GltfRenderState state, GltfPrimitive primitive, Matrix4f pose,
                     int light, int overlay, ShaderInstance shader, boolean mirrored) {
        int face = mirrored ? GltfRenderer.flipFrontFace() : 0;
        try {
            Entry entry = GltfGpuDeformer.eligible(primitive) ? posed(model, state, primitive, shader) : null;
            if (entry == null) entry = acquire(primitive, GltfRenderer.deformedGeometry(model, state, primitive), shader);
            submit(entry, pose, primitive.material().unlit() ? 15728880 : light, overlay, shader);
        } finally {
            if (mirrored) org.lwjgl.opengl.GL11.glFrontFace(face);
        }
    }

    static void draw(GltfPrimitive primitive, GltfDeformedGeometry geometry, Matrix4f pose,
                     int light, int overlay, ShaderInstance shader) {
        submit(acquire(primitive, geometry, shader), pose, primitive.material().unlit() ? 15728880 : light, overlay, shader);
    }

    private static Entry posed(GltfModel model, GltfRenderState state, GltfPrimitive primitive, ShaderInstance shader) {
        Key key = new Key(primitive.shaderVertexOwner(), null, null, shader);
        List<Entry> entries = POSED.computeIfAbsent(key, ignored -> new ArrayList<>());
        long frame = GltfFrame.index();
        Entry oldest = null;
        for (Entry entry : entries) {
            if (entry.pose == state.poseId && entry.posed == primitive.poseSource()) {
                entry.frame = frame;
                GltfRenderMetrics.reuse();
                return entry;
            }
            if (oldest == null || entry.frame < oldest.frame) oldest = entry;
        }
        if (oldest == null || oldest.frame == frame && entries.size() < MAX_POSES && bytes + oldest.buffer.storageBytes() <= BUDGET) {
            oldest = new Entry(oldest == null ? build(primitive, primitive.baseGeometry()) : oldest.buffer.copy());
            entries.add(oldest);
            bytes += oldest.buffer.storageBytes();
            trim(oldest);
        }
        if (!GltfGpuDeformer.update(model, state, primitive, oldest.buffer)) {
            entries.remove(oldest);
            close(oldest);
            return null;
        }
        oldest.pose = state.poseId;
        oldest.posed = primitive.poseSource();
        oldest.frame = frame;
        return oldest;
    }

    private static Entry acquire(GltfPrimitive primitive, GltfDeformedGeometry geometry, ShaderInstance shader) {
        Key key = new Key(primitive.shaderVertexOwner(), geometry.positions(), geometry.normals(), shader);
        Entry entry = CACHE.get(key);
        if (entry != null) {
            GltfRenderMetrics.reuse();
        } else {
            entry = new Entry(build(primitive, geometry));
            if (entry.buffer.storageBytes() <= BUDGET) {
                CACHE.put(key, entry);
                bytes += entry.buffer.storageBytes();
                trim(entry);
            }
        }
        entry.frame = GltfFrame.index();
        return entry;
    }

    static GltfGpuBuffer shared(GltfPrimitive primitive, ShaderInstance shader) {
        Entry entry = acquire(primitive, primitive.baseGeometry(), shader);
        if (primitive.deforms() && !entry.jointed) {
            bytes -= entry.buffer.storageBytes();
            attachJoints(primitive, entry.buffer);
            bytes += entry.buffer.storageBytes();
            entry.jointed = true;
        }
        return entry.buffer;
    }

    private static void attachJoints(GltfPrimitive primitive, GltfGpuBuffer buffer) {
        int[] indices = primitive.indices();
        float[] joints = primitive.joints(), weights = primitive.weights();
        var data = org.lwjgl.system.MemoryUtil.memAlloc(indices.length * GltfGpuBuffer.JOINT_BYTES);
        try {
            for (int index : indices) {
                for (int joint = 0; joint < 4; joint++) data.put((byte) (joints == null ? 0 : joints[index * 4 + joint]));
                for (int joint = 0; joint < 4; joint++) data.putShort((short) Math.round(weights == null ? 0 : weights[index * 4 + joint] * 65535));
                data.putInt(index);
            }
            buffer.attachPackJoints(data.flip());
        } finally {
            org.lwjgl.system.MemoryUtil.memFree(data);
        }
    }

    private static void submit(Entry entry, Matrix4f pose, int light, int overlay, ShaderInstance shader) {
        try {
            entry.buffer.drawWithLighting(new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose),
                    RenderSystem.getProjectionMatrix(), shader, light, overlay, GltfShaderPackCompat.captureEntityState());
        } finally {
            if (entry.buffer.storageBytes() > BUDGET) entry.buffer.close();
        }
    }

    private static GltfGpuBuffer build(GltfPrimitive primitive, GltfDeformedGeometry geometry) {
        BufferBuilder builder = STAGING.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
        GltfMaterial material = primitive.material();
        int[] indices = primitive.indices();
        int[] sequential = new int[indices.length];
        float[] uv = primitive.compatibleUvs();
        float[] colors = primitive.colors();
        boolean baked = GltfShaderMaterialTextures.bakesTint(material);
        float red = baked ? 1 : material.compatibleRed(), green = baked ? 1 : material.compatibleGreen();
        float blue = baked ? 1 : material.compatibleBlue(), alpha = material.compatibleAlpha();
        for (int vertex = 0; vertex < indices.length; vertex++) {
            int index = indices[vertex];
            int vector = index * 3;
            int texture = index * 2;
            int color = index * 4;
            Vertices.entity(builder, geometry.positions()[vector], geometry.positions()[vector + 1], geometry.positions()[vector + 2],
                    GltfMaterial.srgb(colors[color] * red), GltfMaterial.srgb(colors[color + 1] * green),
                    GltfMaterial.srgb(colors[color + 2] * blue), colors[color + 3] * alpha, uv[texture], uv[texture + 1], 0, 0,
                    geometry.normals()[vector], geometry.normals()[vector + 1], geometry.normals()[vector + 2]);
            sequential[vertex] = vertex;
        }
        var rendered = STAGING.end();
        try {
            if (GltfShaderStreamWriter.usesAuthoredTangents(primitive, geometry)
                    && PackLayout.matches(rendered.format())) {
                GltfShaderStreamWriter.writeAuthoredTangents(rendered.vertices(), indices, geometry, new Matrix4f());
            }
            return new GltfGpuBuffer(rendered.format(), rendered.vertices(), sequential);
        } finally {
            rendered.release();
        }
    }

    private static void close(Entry entry) {
        bytes -= entry.buffer.storageBytes();
        entry.buffer.close();
    }

    private static void trim(Entry keep) {
        var fixed = CACHE.values().iterator();
        while (fixed.hasNext() && (CACHE.size() > 256 || bytes > BUDGET)) {
            Entry entry = fixed.next();
            if (entry == keep) continue;
            fixed.remove();
            close(entry);
        }
        var posed = POSED.values().iterator();
        while (posed.hasNext() && (POSED.size() > 256 || bytes > BUDGET)) {
            List<Entry> entries = posed.next();
            if (entries.contains(keep)) continue;
            posed.remove();
            entries.forEach(GltfShaderGeometryCache::close);
        }
    }

    static void beginFrame() {
        if (POSED.isEmpty() || GltfFrame.index() % 100 != 0) return;
        long limit = GltfFrame.index() - 100;
        POSED.values().removeIf(entries -> {
            entries.removeIf(entry -> {
                if (entry.frame >= limit) return false;
                close(entry);
                return true;
            });
            return entries.isEmpty();
        });
    }

    static void clear() {
        GltfGpuDeformer.clear();
        GltfPackProgram.clear();
        for (Entry entry : CACHE.values()) entry.buffer.close();
        for (List<Entry> entries : POSED.values()) for (Entry entry : entries) entry.buffer.close();
        CACHE.clear();
        POSED.clear();
        bytes = 0;
    }

    private record Key(GltfPrimitive primitive, float[] positions, float[] normals, ShaderInstance shader) {
    }
}
