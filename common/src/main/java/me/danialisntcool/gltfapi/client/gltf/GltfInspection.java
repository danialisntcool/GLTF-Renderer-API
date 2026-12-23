package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class GltfInspection {
    private static final int MAX_RECORDED = 256;
    private static final List<Draw> RECORDED = new ArrayList<>();
    private static List<Draw> shown = List.of();
    private static boolean recording;
    private static int level = -1;

    public enum Decision { FULL, PARTIAL, IMPOSTOR }

    record Draw(GltfModel model, GltfRenderOptions options, Matrix4f modelView, Decision decision, int level) {
    }

    public record Entry(ResourceLocation id, boolean loaded, String failure) {
    }

    public record Node(String name, int depth, boolean joint, boolean mesh) {
    }

    public record Memory(long geometry, long previews, long details, long sharedTextures, long reserved, int textures, int shared) {
        public long owned() {
            return geometry + previews + details;
        }
    }

    public record TextureUse(int sourceWidth, int sourceHeight, int width, int height, int bestWidth,
                             long previewBytes, long detailBytes, long reservedBytes) {
    }

    public record Totals(int models, int failures, long geometry, long textures, long reserved, long caches) {
    }

    private GltfInspection() {
    }

    public static List<Entry> entries() {
        Map<ResourceLocation, Entry> result = new TreeMap<>();
        var manager = GltfModelManager.getInstance();
        manager.failures().forEach((id, failure) -> result.put(id, new Entry(id, false, failure)));
        manager.models().keySet().forEach(id -> result.put(id, new Entry(id, true, null)));
        return List.copyOf(result.values());
    }

    public static List<Integer> nodeOrder(GltfModel model) {
        List<Integer> order = new ArrayList<>();
        for (int node = 0; node < model.nodeNames().size(); node++) {
            if (model.parent(node) < 0) descend(model, node, order);
        }
        return order;
    }

    private static void descend(GltfModel model, int root, List<Integer> order) {
        var pending = new java.util.ArrayDeque<Integer>();
        pending.push(root);
        while (!pending.isEmpty()) {
            int node = pending.pop();
            order.add(node);
            int[] children = model.children(node);
            for (int index = children.length - 1; index >= 0; index--) pending.push(children[index]);
        }
    }

    public static Node node(GltfModel model, int index) {
        int depth = 0;
        for (int parent = model.parent(index); parent >= 0; parent = model.parent(parent)) depth++;
        return new Node(model.nodeNames().get(index), depth, model.jointNodes().get(index), model.hasMesh(index));
    }

    public static Memory memory(GltfModel model) {
        var manager = GltfModelManager.getInstance();
        long previews = 0, details = 0, shared = 0, reserved = 0;
        int sharedCount = 0;
        for (ResourceLocation id : model.textures()) {
            var use = manager.textureUse(id);
            if (use == null) continue;
            reserved += use.reservedBytes();
            boolean isShared = manager.models().values().stream().anyMatch(other -> other != model && other.usesTexture(id));
            if (isShared) {
                shared += use.previewBytes() + use.detailBytes();
                sharedCount++;
            } else {
                previews += use.previewBytes();
                details += use.detailBytes();
            }
        }
        return new Memory(model.uploadedBytes(), previews, details, shared, reserved, model.textures().size(), sharedCount);
    }

    public static Totals totals() {
        var manager = GltfModelManager.getInstance();
        var textures = manager.textureStats();
        long geometry = 0;
        for (GltfModel model : manager.models().values()) geometry += model.uploadedBytes();
        return new Totals(manager.models().size(), manager.failures().size(), geometry, textures.residentBytes(),
                textures.pendingBytes(), GltfGuiIconCache.storageBytes() + GltfImpostors.storageBytes() + GltfSceneColor.storageBytes()
                + GltfShaderGeometryCache.storageBytes() + GltfPersistentStream.allocatedBytes());
    }

    public static TextureUse textureUse(ResourceLocation id) {
        return GltfModelManager.getInstance().textureUse(id);
    }

    public static void recording(boolean enabled) {
        recording = enabled;
        RECORDED.clear();
        shown = List.of();
        if (!enabled) GltfDebugDraw.clear();
    }

    static boolean recording() {
        return recording;
    }

    public static void level(int value) {
        level = value;
    }

    static void record(GltfModel model, GltfRenderOptions options, Matrix4f modelView, Decision decision) {
        if (RECORDED.size() < MAX_RECORDED) RECORDED.add(new Draw(model, options, new Matrix4f(modelView), decision, level));
    }

    static void beginFrame() {
        if (!recording) return;
        shown = List.copyOf(RECORDED);
        RECORDED.clear();
    }

    public static int recorded() {
        return shown.size();
    }

    public static java.util.Set<Integer> shownColors() {
        java.util.Set<Integer> colors = new java.util.HashSet<>();
        for (Draw draw : shown) colors.add(color(draw));
        return colors;
    }

    public static void drawWorld(boolean bounds, boolean skeleton, boolean wireframe) {
        GltfWorldQueue.beforeOverlays();
        if (RECORDED.isEmpty()) return;
        if (wireframe) {
            for (Draw draw : RECORDED) {
                if (draw.decision != Decision.IMPOSTOR) {
                    GltfDebugDraw.mesh(draw.model, draw.options, draw.modelView, null, null, color(draw), true);
                }
            }
        }
        if (!bounds && !skeleton) return;
        try (var lines = new GltfDebugDraw.Lines(true)) {
            for (Draw draw : RECORDED) {
                GltfRenderState state = draw.model.renderState(draw.options);
                float[] box = state.box(draw.model);
                if (bounds) lines.box(draw.modelView, box, color(draw));
                if (skeleton) lines.skeleton(draw.model, state, draw.modelView, markerSize(box), -1);
            }
        }
    }

    public static int color(Decision decision) {
        return switch (decision) {
            case FULL -> 0xFF7BC47F;
            case PARTIAL -> 0xFFE6B450;
            case IMPOSTOR -> 0xFFC79BF2;
        };
    }

    private static int color(Draw draw) {
        if (draw.level < 0 || draw.decision == Decision.IMPOSTOR) return color(draw.decision);
        return LEVELS[Math.min(draw.level, LEVELS.length - 1)];
    }

    public static final int[] LEVELS = {0xFF6FA8FF, 0xFF5CC9C9, 0xFFF08A4B, 0xFFE5736B};

    static float markerSize(float[] box) {
        float x = box[3] - box[0], y = box[4] - box[1], z = box[5] - box[2];
        return (float) Math.sqrt(x * x + y * y + z * z) * 0.012F;
    }
}