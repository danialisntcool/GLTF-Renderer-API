package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import me.danialisntcool.gltfapi.generated.ModMetadata;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import it.unimi.dsi.fastutil.ints.IntArrays;
import it.unimi.dsi.fastutil.ints.IntComparator;

import java.util.ArrayList;

public final class GltfBlendQueue implements AutoCloseable {
    private static final class Draw {
        final Matrix4f pose = new Matrix4f();
        GltfModel model;
        GltfRenderState state;
        GltfPrimitive primitive;
        boolean mirrored;
        int light, overlay;
        float dissolve, distance;
    }

    private static final GltfBlendQueue WORLD = new GltfBlendQueue(null);
    private static final GltfBlendQueue BEHIND = new GltfBlendQueue(null);
    private static final GltfBlendQueue BATCH = new GltfBlendQueue(null);
    private static GltfBlendQueue batch;
    private static int worldTarget = -1;
    private final GltfBlendQueue previous;
    private final ArrayList<Draw> draws = new ArrayList<>();
    private final int[] order = new int[ModMetadata.WORLD_QUEUE_LIMIT];
    private final IntComparator farFirst = (a, b) -> {
        int result = Float.compare(draws.get(b).distance, draws.get(a).distance);
        return result == 0 ? Integer.compare(a, b) : result;
    };
    private int count;

    private GltfBlendQueue(GltfBlendQueue previous) {
        this.previous = previous;
    }

    public static GltfBlendQueue beginBatch() {
        return batch = batch == null ? BATCH : new GltfBlendQueue(batch);
    }

    static void beginWorld(int target) {
        cancelWorld();
        worldTarget = target;
    }

    static void cancelWorld() {
        worldTarget = -1;
        WORLD.close();
        BEHIND.close();
    }

    static void endWorld() {
        int target = worldTarget;
        worldTarget = -1;
        BEHIND.flushTo(target);
        WORLD.flushTo(target);
    }

    static boolean waiting() {
        return WORLD.count > 0;
    }

    static void flushBehind() {
        BEHIND.flushTo(worldTarget);
    }

    private void flushTo(int target) {
        if (target < 0 || count == 0) return;
        int previousTarget = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        try {
            if (previousTarget != target) GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target);
            flush();
        } finally {
            if (previousTarget != target) GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousTarget);
        }
    }

    static GltfBlendQueue target(GltfModel model) {
        if ((worldTarget < 0 && batch == null) || model.requiresCpuDeformation() ||
                GltfShaderPackCompat.isShaderPackInUse() || GltfRenderer.drawsGui())
            return null;
        float[] color = RenderSystem.getShaderColor();
        if (color[0] != 1 || color[1] != 1 || color[2] != 1 || color[3] != 1) return null;
        return worldTarget >= 0 && GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) == worldTarget
                ? WORLD : batch;
    }

    static boolean defer(GltfModel model, GltfRenderState state, GltfPrimitive primitive, Matrix4f view,
                         Matrix4f local, int light, int overlay, float dissolve, float distance) {
        GltfBlendQueue queue = target(model);
        if (queue == null) return false;
        if (queue == WORLD && GltfWorldQueue.beforeTerrain() && GltfWorldQueue.hiddenByTerrain(model, state, view)) queue = BEHIND;
        if (queue.count == queue.order.length) queue.flush();
        if (queue.count == queue.draws.size()) queue.draws.add(new Draw());
        Draw draw = queue.draws.get(queue.count);
        draw.pose.set(view).mul(local);
        draw.mirrored = model.mirrored(primitive, state, local);
        draw.model = model;
        draw.state = state;
        draw.primitive = primitive;
        draw.light = light;
        draw.overlay = overlay;
        draw.dissolve = dissolve;
        draw.distance = distance;
        queue.order[queue.count] = queue.count;
        queue.count++;
        return true;
    }

    public void flush() {
        if (count == 0) return;
        try (var ignored = GltfNativeState.forModels()) {
            GltfNativeState.useWorldLight();
            GltfSceneColor.refresh();
            IntArrays.quickSort(order, 0, count, farFirst);
            for (int i = 0; i < count; i++) {
                Draw draw = draws.get(order[i]);
                GltfRenderer.renderPrimitive(draw.model, draw.state, draw.primitive, draw.pose,
                        draw.mirrored, draw.light, draw.overlay, draw.dissolve);
            }
        } finally {
            clear();
        }
    }

    @Override
    public void close() {
        if (this != WORLD && this != BEHIND) batch = previous;
        clear();
    }

    private void clear() {
        while (count > 0) {
            Draw draw = draws.get(--count);
            draw.state = null;
            draw.model = null;
            draw.primitive = null;
        }
    }
}
