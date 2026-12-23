package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.systems.RenderSystem;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import me.danialisntcool.gltfapi.generated.ModMetadata;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class GltfNativeBatch implements AutoCloseable {
    private static final java.util.ArrayDeque<FloatArrayList> POOL = new java.util.ArrayDeque<>();
    private static long retainedBytes;
    private static final int MIRRORED = 1;
    private static final int DISSOLVING = 2;
    private static final Matrix4f IDENTITY = new Matrix4f();
    private final GltfBatchPoses poses = new GltfBatchPoses();
    private final List<Map<GltfPrimitive, FloatArrayList>> groups = List.of(new LinkedHashMap<>(), new LinkedHashMap<>(),
            new LinkedHashMap<>(), new LinkedHashMap<>());
    private final Runnable beforeFlush;
    private final Matrix4f basePose = new Matrix4f();
    private final Matrix4f pose = new Matrix4f();
    private final Matrix4f nodeLocal = new Matrix4f();
    private final GltfNodeCuller culler = new GltfNodeCuller();
    private final Matrix3f normal = new Matrix3f();
    private final float[] instance = new float[32];
    private static final FloatArrayList MERGED = new FloatArrayList();
    private final FloatArrayList palettes = new FloatArrayList();
    private final Object2IntOpenHashMap<Pose> poseOffsets = new Object2IntOpenHashMap<>();
    private int packedFloats;
    private boolean fullLight;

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

    public GltfNativeBatch() {
        this(() -> {});
    }

    GltfNativeBatch(Runnable beforeFlush) {
        this.beforeFlush = beforeFlush;
    }

    boolean isEmpty() {
        return packedFloats == 0;
    }

    public void add(GltfModel model, Matrix4f transform, int light, int overlay, GltfRenderOptions options) {
        submit(model, transform, light, overlay, options);
    }

    public boolean submit(GltfModel model, Matrix4f transform, int light, int overlay, GltfRenderOptions options) {
        GltfRenderState state = poses.get(model, options);
        Matrix4f modelView = culler.modelView(transform);
        var coverage = culler.begin(model, state, modelView);
        if (coverage == GltfNodeCuller.Coverage.OUTSIDE) return false;
        if (GltfInspection.recording()) GltfInspection.record(model, options, modelView, GltfRenderer.decision(coverage));
        add(model, state, modelView, light, overlay, options, coverage);
        return true;
    }

    boolean addWorld(GltfModel model, GltfRenderState state, Matrix4f modelView, int light, int overlay,
                     GltfRenderOptions options, GltfNodeCuller worldCuller, GltfNodeCuller.Coverage coverage) {
        if (coverage == GltfNodeCuller.Coverage.PARTIAL && GltfNodeCuller.enabled()) culler.copy(worldCuller);
        else coverage = GltfNodeCuller.Coverage.INSIDE;
        add(model, state, modelView, light, overlay, options, coverage);
        return true;
    }

    GltfRenderState pose(GltfModel model, GltfRenderOptions options) {
        return poses.get(model, options);
    }

    private void add(GltfModel model, GltfRenderState state, Matrix4f modelView, int light, int overlay,
                     GltfRenderOptions options, GltfNodeCuller.Coverage coverage) {
        boolean partial = coverage == GltfNodeCuller.Coverage.PARTIAL;
        float dissolve = options.dissolve();
        boolean transmits = model.hasTransmission(options) && GltfTransmission.usesScene();
        var streaming = GltfModelManager.getInstance().streaming();
        boolean gui = streaming != null && GltfRenderer.drawsGui();
        for (GltfPrimitive primitive : model.primitives(options)) {
            if (!state.visibleNodes().get(primitive.nodeIndex())) continue;
            if (streaming != null) streaming.request(model, state, primitive, modelView, gui);
            boolean transmit = transmits && GltfTransmission.deferrable(model, primitive);
            Matrix4f node = state.transforms()[primitive.nodeIndex()];
            boolean mirroredNode = model.mirrored(primitive, state, node);
            basePose.set(modelView).mul(node);
            for (Matrix4f local : primitive.instances()) {
                pose.set(basePose).mul(local);
                if (partial && !culler.visible(model, state, primitive, node.mul(local, nodeLocal))) continue;
                if (primitive.material().blends(transmits)) {
                    node.mul(local, nodeLocal);
                    float distance = GltfRenderer.primitiveDistanceSquared(model, state, primitive, nodeLocal, modelView);
                    if (GltfBlendQueue.defer(model, state, primitive, modelView, nodeLocal, light, overlay, dissolve, distance)) continue;
                }
                if (transmit) GltfTransmission.add(model, state, primitive, modelView, pose, light, overlay,
                        mirroredNode ^ flips(primitive, local), dissolve);
                else add(model, state, primitive, pose, light, overlay, mirroredNode ^ flips(primitive, local), dissolve);
            }
        }
    }

    static boolean flips(GltfPrimitive primitive, Matrix4f instance) {
        return primitive.skinIndex() < 0 && (instance.properties() & Matrix4f.PROPERTY_IDENTITY) == 0
                && instance.determinant3x3() < 0;
    }

    void add(GltfModel model, GltfRenderState state, GltfPrimitive primitive, Matrix4f pose, int light, int overlay,
             boolean mirrored, float dissolve) {
        GltfPrimitive draw = primitive.deforms() ? primitive : primitive.materialOwner();
        var target = groups.get((mirrored ? MIRRORED : 0) + (dissolve != 0 ? DISSOLVING : 0));
        int capacity = Math.min(GltfInstanceBuffer.maxInstances() * 32, ModMetadata.STAGING_BYTES / Float.BYTES);
        int morphs = draw.morphTargetCount();
        Pose key = !draw.deforms() ? null : new Pose(morphs == 0 ? null : state.morphWeights()[draw.nodeIndex()],
                draw.skinIndex() < 0 ? null : model.skinMatrices(draw, state), morphs);
        int needed = key == null || poseOffsets.containsKey(key) ? 32 : 32 + GltfPoseBuffer.size(model, state, draw);
        if (packedFloats + needed > capacity) {
            flush();
            if (key != null) needed = 32 + GltfPoseBuffer.size(model, state, draw);
        }
        if (needed > capacity) throw new IllegalStateException("A pose exceeds the instance staging limit");
        pack(pose, light, overlay, instance, normal);
        instance[23] = dissolve;
        if (key != null) {
            int offset = poseOffsets.getOrDefault(key, -1);
            if (offset < 0) poseOffsets.put(key, offset = GltfPoseBuffer.append(palettes, model, state, draw));
            // The spare fourth component of the first normal column addresses the pose in RGBA texels.
            instance[19] = offset;
        }
        FloatArrayList instances = target.computeIfAbsent(draw, ignored -> acquire());
        instances.addElements(instances.size(), instance);
        packedFloats += needed;
    }

    static void pack(Matrix4f pose, int light, int overlay, float[] output, Matrix3f normal) {
        pose.get(output, 0);
        normal.set(pose).invert().transpose();
        output[16] = normal.m00(); output[17] = normal.m01(); output[18] = normal.m02(); output[19] = 0;
        output[20] = normal.m10(); output[21] = normal.m11(); output[22] = normal.m12(); output[23] = 0;
        output[24] = normal.m20(); output[25] = normal.m21(); output[26] = normal.m22(); output[27] = 0;
        output[28] = light & 65535; output[29] = light >>> 16 & 65535;
        output[30] = overlay & 65535; output[31] = overlay >>> 16 & 65535;
    }

    // Ignores the light map, which can be darkened by effects while a picture is taken.
    void flushFullLight() {
        fullLight = true;
        try {
            flush();
        } finally {
            fullLight = false;
        }
    }

    public void flush() {
        if (isEmpty()) return;
        RenderSystem.assertOnRenderThread();
        beforeFlush.run();
        try (GltfNativeState ignored = GltfNativeState.forModels()) {
            GltfNativeState.useWorldLight();
            if (fullLight) RenderSystem.setShaderTexture(2, GltfRenderer.WHITE_TEXTURE);
            MERGED.clear();
            for (var kind : groups) for (var instances : kind.values()) MERGED.addElements(MERGED.size(), instances.elements(), 0, instances.size());
            int texture = GltfInstanceBuffer.upload(MERGED.elements(), 0, MERGED.size(), palettes.elements(), palettes.size());
            try {
                int base = 0;
                for (int kind = 0; kind < groups.size(); kind++) {
                    if (groups.get(kind).isEmpty()) continue;
                    boolean mirrored = (kind & MIRRORED) != 0;
                    int face = mirrored ? GltfRenderer.flipFrontFace() : 0;
                    try {
                        base = drawGroup(kind, base, texture);
                    } finally {
                        if (mirrored) GL11.glFrontFace(face);
                    }
                }
            } finally {
                GltfInstanceBuffer.submitted(texture);
            }
        } finally {
            close();
        }
    }

    // Offsets are in RGBA texels and follow the order in which the groups were merged.
    private int drawGroup(int kind, int base, int texture) {
        int poses = MERGED.size() / 4;
        for (var entry : groups.get(kind).entrySet()) {
            GltfPrimitive primitive = entry.getKey();
            int size = entry.getValue().size();
            var shader = GltfRenderer.configureNativeShader(primitive, 0, 0, GltfRenderer.nativeShader(primitive, (kind & DISSOLVING) != 0));
            RenderSystem.setShader(() -> shader);
            shader.getUniform("HasInstances").set(1);
            try {
                shader.getUniform("InstanceBase").set(base);
                shader.getUniform("PoseBase").set(poses);
                primitive.vertexBuffer().drawInstances(IDENTITY, RenderSystem.getProjectionMatrix(), shader, size / 32, texture);
            } finally {
                shader.getUniform("HasInstances").set(0);
            }
            base += size / 4;
        }
        return base;
    }

    @Override
    public void close() {
        for (var kind : groups) {
            for (var instances : kind.values()) recycle(instances);
            kind.clear();
        }
        poses.clear();
        poseOffsets.clear();
        palettes.clear();
        packedFloats = 0;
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
