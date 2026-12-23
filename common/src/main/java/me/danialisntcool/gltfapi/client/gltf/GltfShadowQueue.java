package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import me.danialisntcool.gltfapi.api.client.GltfRenderContext;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import me.danialisntcool.gltfapi.client.platform.DrawType;
import me.danialisntcool.gltfapi.client.platform.Vertices;
import net.minecraft.client.renderer.GameRenderer;

import java.util.LinkedHashMap;
import java.util.Map;

// Collects the models of a shader pack's shadow pass. An invisible marker in the buffers of the pass says when to draw them.
final class GltfShadowQueue {
    private static final Map<GltfShaderPackCompat.EntityState, GltfCompatibleBatch> BATCHES = new LinkedHashMap<>();
    private static final DrawType MARKER = new DrawType("gltf_shadow_marker", DefaultVertexFormat.POSITION_TEX, VertexFormat.Mode.QUADS, 256, false,
            GltfShadowQueue::drawAtMarker, () -> {}) {
        @Override
        protected void submit(Runnable draw) {
            drawAtMarker();
            draw.run();
        }
    };
    private static boolean marked;
    private static boolean drawing;
    private static boolean unavailable;

    private GltfShadowQueue() {
    }

    static boolean accepts(GltfRenderContext context) {
        return !unavailable && !drawing && GltfClientConfig.WORLD_BATCHING.get()
                && GltfClientConfig.SHADER_GEOMETRY_CACHE.get() && GltfPackProgram.available()
                && GltfShaderPackCompat.isWorldSource(context.buffers()) && GltfShaderPackCompat.worldState(context.buffers()) != null;
    }

    static void add(GltfModel model, GltfRenderContext context) {
        var state = GltfShaderPackCompat.worldState(context.buffers());
        var pose = context.options().transform(new org.joml.Matrix4f(context.poseStack().last().pose()));
        BATCHES.computeIfAbsent(state, ignored -> new GltfCompatibleBatch(true)).submit(model, pose, new org.joml.Matrix3f(pose).invert().transpose(),
                context.buffers(), context.packedLight(), context.packedOverlay(), context.options(), context.renderMode());
        if (!marked) {
            var marker = context.buffers().getBuffer(MARKER);
            for (int corner = 0; corner < 4; corner++) Vertices.textured(marker, 0, 0, 0, 0, 0);
            marked = true;
        }
    }

    private static void drawAtMarker() {
        marked = false;
        if (!drawing) draw();
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
    }

    private static void draw() {
        if (BATCHES.isEmpty()) return;
        drawing = true;
        var before = GltfShaderPackCompat.captureEntityState();
        try (var ignored = new GltfNativeState()) {
            for (var entry : BATCHES.entrySet()) {
                GltfShaderPackCompat.applyEntityState(entry.getKey());
                try (var phase = GltfShaderPackCompat.enterPhase(entry.getKey())) {
                    entry.getValue().flush();
                }
            }
        } finally {
            BATCHES.values().forEach(GltfCompatibleBatch::close);
            BATCHES.clear();
            drawing = false;
            if (before != null) GltfShaderPackCompat.applyEntityState(before);
        }
    }

    static void beginLevel() {
        if (BATCHES.isEmpty()) return;
        clear();
        unavailable = true;
        GltfShaderPackCompat.missing("batching of shadows", "the marker was not drawn");
    }

    static void clear() {
        BATCHES.values().forEach(GltfCompatibleBatch::close);
        BATCHES.clear();
        marked = false;
        unavailable = false;
    }
}
