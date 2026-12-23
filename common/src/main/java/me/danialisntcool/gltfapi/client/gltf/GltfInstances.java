package me.danialisntcool.gltfapi.client.gltf;

import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import me.danialisntcool.gltfapi.generated.ModMetadata;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class GltfInstances {
    static final int FLOATS = 32;
    private static final ArrayDeque<FloatArrayList> POOL = new ArrayDeque<>();
    private static final FloatArrayList MERGED = new FloatArrayList();
    private static long retainedBytes;

    interface Drawer {
        void draw(GltfPrimitive mesh, int firstTexel, int copies);
    }

    private record Pose(float[] weights, float[] matrices, int count) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Pose pose && weights == pose.weights && matrices == pose.matrices && count == pose.count;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(weights) * 31 + System.identityHashCode(matrices);
        }
    }

    private final List<Map<GltfPrimitive, FloatArrayList>> kinds = new ArrayList<>();
    private final FloatArrayList palettes = new FloatArrayList();
    private final Object2IntOpenHashMap<Pose> poseOffsets = new Object2IntOpenHashMap<>();
    private final float[] header = new float[FLOATS];
    private final Matrix3f normal = new Matrix3f();
    private int used;

    GltfInstances(int kinds) {
        for (int kind = 0; kind < kinds; kind++) this.kinds.add(new LinkedHashMap<>());
        poseOffsets.defaultReturnValue(-1);
    }

    boolean isEmpty() {
        return used == 0;
    }

    boolean isEmpty(int kind) {
        return kinds.get(kind).isEmpty();
    }

    boolean add(int kind, GltfPrimitive mesh, GltfModel model, GltfRenderState state, GltfPrimitive source, Matrix4f pose,
                int light, int overlay, float dissolve, int tint) {
        int capacity = Math.min(GltfInstanceBuffer.maxInstances() * FLOATS, ModMetadata.STAGING_BYTES / Float.BYTES);
        int morphs = source.morphTargetCount();
        Pose key = !source.deforms() ? null : new Pose(morphs == 0 ? null : state.morphWeights()[source.nodeIndex()],
                source.skinIndex() < 0 ? null : model.skinMatrices(source, state), morphs);
        int offset = key == null ? 0 : poseOffsets.getInt(key);
        int needed = FLOATS + (offset < 0 ? GltfPoseBuffer.size(model, state, source) : 0);
        if (used + needed > capacity) {
            if (used == 0) throw new IllegalStateException("A pose exceeds the instance staging limit");
            return false;
        }
        if (offset < 0) poseOffsets.put(key, offset = GltfPoseBuffer.append(palettes, model, state, source));
        pack(pose, light, overlay, header, normal);
        header[19] = offset;
        header[23] = dissolve;
        header[27] = tint;
        FloatArrayList copies = kinds.get(kind).computeIfAbsent(mesh, ignored -> acquire());
        copies.addElements(copies.size(), header);
        used += needed;
        return true;
    }

    // The unused fourth components of the normal matrix hold the pose, the dissolve share and the tint of the copy.
    // A part that is squeezed flat has no inverse, but its surface still faces somewhere.
    static Matrix3f normal(Matrix4f pose, Matrix3f target) {
        return pose.determinant3x3() == 0 ? pose.cofactor3x3(target) : target.set(pose).invert().transpose();
    }

    static void pack(Matrix4f pose, int light, int overlay, float[] output, Matrix3f normal) {
        pose.get(output, 0);
        normal(pose, normal);
        output[16] = normal.m00(); output[17] = normal.m01(); output[18] = normal.m02(); output[19] = 0;
        output[20] = normal.m10(); output[21] = normal.m11(); output[22] = normal.m12(); output[23] = 0;
        output[24] = normal.m20(); output[25] = normal.m21(); output[26] = normal.m22(); output[27] = 0;
        output[28] = light & 65535; output[29] = light >>> 16 & 65535;
        output[30] = overlay & 65535; output[31] = overlay >>> 16 & 65535;
    }

    int upload() {
        MERGED.clear();
        for (var kind : kinds) for (var copies : kind.values()) MERGED.addElements(MERGED.size(), copies.elements(), 0, copies.size());
        return GltfInstanceBuffer.upload(MERGED.elements(), 0, MERGED.size(), palettes.elements(), palettes.size());
    }

    int poses() {
        return MERGED.size() / 4;
    }

    void each(int kind, Drawer drawer) {
        int texel = 0;
        for (int before = 0; before < kind; before++) for (var copies : kinds.get(before).values()) texel += copies.size() / 4;
        for (var entry : kinds.get(kind).entrySet()) {
            drawer.draw(entry.getKey(), texel, entry.getValue().size() / FLOATS);
            texel += entry.getValue().size() / 4;
        }
    }

    void clear() {
        for (var kind : kinds) {
            for (var copies : kind.values()) recycle(copies);
            kind.clear();
        }
        poseOffsets.clear();
        palettes.clear();
        used = 0;
    }

    private static void recycle(FloatArrayList data) {
        data.clear();
        long size = (long) data.elements().length * Float.BYTES;
        if (POOL.size() < 64 && size + retainedBytes <= ModMetadata.STAGING_BYTES) {
            POOL.addLast(data);
            retainedBytes += size;
        }
    }

    private static FloatArrayList acquire() {
        FloatArrayList data = POOL.pollFirst();
        if (data == null) return new FloatArrayList();
        retainedBytes -= (long) data.elements().length * Float.BYTES;
        return data;
    }

    static void clearPool() {
        MERGED.clear();
        MERGED.trim();
        POOL.clear();
        retainedBytes = 0;
    }
}
