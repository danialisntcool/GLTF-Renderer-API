package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.platform.Platform;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import me.danialisntcool.gltfapi.api.client.GltfApi;
import me.danialisntcool.gltfapi.api.client.GltfBounds;
import me.danialisntcool.gltfapi.api.client.GltfDrawResult;
import me.danialisntcool.gltfapi.api.client.GltfMaterialRenderers;
import me.danialisntcool.gltfapi.api.client.GltfModelHandle;
import me.danialisntcool.gltfapi.api.client.GltfRenderContext;
import me.danialisntcool.gltfapi.api.client.GltfRenderRequest;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import me.danialisntcool.gltfapi.generated.ModMetadata;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3fc;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class GltfWorldQueue {
    private static final Map<GltfShaderPackCompat.EntityState, List<GltfRenderRequest>> REQUESTS = new LinkedHashMap<>();
    private static final ArrayDeque<List<GltfRenderRequest>> FREE = new ArrayDeque<>();
    private static final Matrix4f VIEW = new Matrix4f();
    private static final Matrix4f MODEL_VIEW = new Matrix4f();
    private static final Matrix4f RELATIVE = new Matrix4f();
    private static final Vector3f MINIMUM = new Vector3f(), MAXIMUM = new Vector3f(), LOW = new Vector3f(), HIGH = new Vector3f();
    private static final GltfNodeCuller CULLER = new GltfNodeCuller();
    private static final GltfNativeBatch NATIVE = new GltfNativeBatch();
    private static int requestCount;
    private static Vec3 camera;
    private static boolean collecting;
    private static boolean beforeTerrain;
    private static boolean inLevel;
    private static final Matrix4f PROJECTION = new Matrix4f();
    private static final int[] VIEWPORT = new int[4];
    private static boolean flushing;
    private static int drawTarget;

    public enum Stage { ENTITIES, BLOCK_ENTITIES, PARTICLES, LEVEL, OTHER }

    public static void beginLevel(Matrix4f view, Vec3 position) {
        if (GltfRenderer.isRenderingShadowPass()) return;
        GltfShadowQueue.beginLevel();
        begin(view, position);
    }

    public static void terrainDrawn(Matrix4f projection) {
        if (collecting && camera != null) {
            GltfOcclusion.capture(VIEW, projection, camera);
            Fog.rememberLevel();
        }
    }

    static void begin(Matrix4f view, Vec3 position) {
        if (camera != null && !flushing) {
            var outer = new Outer(new Matrix4f(VIEW), new Matrix4f(PROJECTION), VIEWPORT.clone(), camera, drawTarget, collecting, beforeTerrain);
            finishOuter();
            OUTER.push(outer);
        }
        reset();
        GltfFrame.viewportChanged();
        VIEW.set(view);
        PROJECTION.set(RenderSystem.getProjectionMatrix());
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, VIEWPORT);
        camera = position;
        drawTarget = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        collecting = beforeTerrain = inLevel = true;
        GltfTransmission.beginWorld(drawTarget);
        GltfBlendQueue.beginWorld(drawTarget);
    }

    // A mirror or portal mod renders another level in the middle of this one. Its queue replaces ours, so draw ours first.
    private record Outer(Matrix4f view, Matrix4f projection, int[] viewport, Vec3 camera, int target, boolean collecting, boolean beforeTerrain) {}

    private static final ArrayDeque<Outer> OUTER = new ArrayDeque<>();

    private static void resumeOuter() {
        Outer outer = OUTER.pop();
        VIEW.set(outer.view);
        PROJECTION.set(outer.projection);
        System.arraycopy(outer.viewport, 0, VIEWPORT, 0, 4);
        camera = outer.camera;
        drawTarget = outer.target;
        collecting = outer.collecting;
        beforeTerrain = outer.beforeTerrain;
        inLevel = true;
        GltfFrame.viewportChanged();
        GltfTransmission.beginWorld(drawTarget);
        GltfBlendQueue.beginWorld(drawTarget);
    }

    private static void finishOuter() {
        int[] port = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, port);
        Matrix4f projection = new Matrix4f(RenderSystem.getProjectionMatrix());
        var sorting = RenderSystem.getVertexSorting();
        try {
            RenderSystem.setProjectionMatrix(new Matrix4f(PROJECTION), sorting);
            GL11.glViewport(VIEWPORT[0], VIEWPORT[1], VIEWPORT[2], VIEWPORT[3]);
            var inverse = Platform.replaceInverseView(new org.joml.Matrix3f(VIEW).transpose());
            boolean fog = Fog.swapLevel();
            try {
                Platform.withCamera(VIEW, () -> {
                    finish();
                    endBlends();
                });
            } finally {
                if (fog) Fog.swapLevel();
                Platform.restoreInverseView(inverse);
            }
        } finally {
            RenderSystem.setProjectionMatrix(projection, sorting);
            GL11.glViewport(port[0], port[1], port[2], port[3]);
        }
    }

    static boolean inLevel() {
        return inLevel;
    }

    static boolean beforeTerrain() {
        return beforeTerrain;
    }

    static boolean hiddenByTerrain(GltfModel model, GltfRenderState state, Matrix4f view) {
        return GltfTranslucentTerrain.hides(model, state, view, camera);
    }

    public static void finished(Stage stage) {
        if (GltfRenderer.isRenderingShadowPass()) return;
        long start = GltfRenderMetrics.beginSubmission();
        try {
            if (stage == Stage.ENTITIES) flush();
            if (stage == Stage.BLOCK_ENTITIES) finish();
            GltfSceneColor.invalidate();
            if (stage == Stage.PARTICLES) {
                if (Minecraft.useShaderTransparency()) Fog.remember();
                else endBlends();
            }
            if (stage == Stage.LEVEL) {
                if (Fog.waiting) endAfterComposition();
                reset();
                if (!OUTER.isEmpty()) resumeOuter();
            }
        } finally {
            GltfRenderMetrics.endSubmission(start);
        }
    }

    // Fabulous graphics add water and other translucent layers to the picture after the particles.
    // Models in front of them have to wait, or they would cover the water behind them.
    private static void endAfterComposition() {
        if (GltfBlendQueue.waiting() || GltfTransmission.waiting()) restoreDepth();
        Fog.swap();
        try {
            Platform.withCamera(VIEW, GltfWorldQueue::endBlends);
        } finally {
            Fog.swap();
            Fog.waiting = false;
        }
    }

    static void beforeOverlays() {
        if (Fog.waiting) restoreDepth();
    }

    // The composition overwrites the depth of the picture. The layer with the water still has it.
    private static void restoreDepth() {
        var game = Minecraft.getInstance();
        var picture = game.getMainRenderTarget();
        var layer = game.levelRenderer.getTranslucentTarget();
        if (layer == null || picture.frameBufferId != drawTarget) return;
        picture.copyDepthFrom(layer);
        picture.bindWrite(false);
    }

    private static final class Fog {
        private static boolean waiting;
        private static float start, end;
        private static com.mojang.blaze3d.shaders.FogShape shape;

        private static final float[] LEVEL = new float[2];
        private static com.mojang.blaze3d.shaders.FogShape levelShape;

        static void rememberLevel() {
            LEVEL[0] = RenderSystem.getShaderFogStart();
            LEVEL[1] = RenderSystem.getShaderFogEnd();
            levelShape = RenderSystem.getShaderFogShape();
        }

        static boolean swapLevel() {
            if (levelShape == null) return false;
            float start = RenderSystem.getShaderFogStart(), end = RenderSystem.getShaderFogEnd();
            var shape = RenderSystem.getShaderFogShape();
            RenderSystem.setShaderFogStart(LEVEL[0]);
            RenderSystem.setShaderFogEnd(LEVEL[1]);
            RenderSystem.setShaderFogShape(levelShape);
            LEVEL[0] = start;
            LEVEL[1] = end;
            levelShape = shape;
            return true;
        }

        static void remember() {
            waiting = true;
            start = RenderSystem.getShaderFogStart();
            end = RenderSystem.getShaderFogEnd();
            shape = RenderSystem.getShaderFogShape();
        }

        static void swap() {
            float oldStart = RenderSystem.getShaderFogStart(), oldEnd = RenderSystem.getShaderFogEnd();
            var oldShape = RenderSystem.getShaderFogShape();
            RenderSystem.setShaderFogStart(start);
            RenderSystem.setShaderFogEnd(end);
            RenderSystem.setShaderFogShape(shape);
            start = oldStart;
            end = oldEnd;
            shape = oldShape;
        }
    }

    static void endBlends() {
        beforeTerrain = false;
        GltfTransmission.endWorld();
        GltfSceneColor.invalidate();
        GltfBlendQueue.endWorld();
        GltfFrame.viewportChanged();
        camera = null;
    }

    static void finish() {
        collecting = false;
        flush();
        if (GltfImpostors.waiting()) {
            int target = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawTarget);
            try {
                GltfImpostors.flush(VIEW);
            } finally {
                GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target);
            }
        }
        GltfTransmission.flushBehind();
        GltfSceneColor.invalidate();
        GltfBlendQueue.flushBehind();
        beforeTerrain = false;
    }

    private static boolean tinted() {
        float[] color = RenderSystem.getShaderColor();
        return color[0] != 1 || color[1] != 1 || color[2] != 1 || color[3] != 1;
    }

    public static GltfDrawResult submitModel(GltfModelHandle handle, GltfRenderContext context) {
        GltfModel model = GltfModelManager.getInstance().findModel(handle.location());
        if (model == null) return GltfDrawResult.NOT_LOADED;
        if (GltfRenderer.isRenderingShadowPass() && !model.requiresCpuDeformation() && GltfMaterialRenderers.find(handle.location()) == null
                && GltfShadowQueue.accepts(context)) {
            if (!isVisible(context, model)) return GltfDrawResult.CULLED;
            GltfShadowQueue.add(model, context);
            return GltfDrawResult.QUEUED;
        }
        if (!collecting || camera == null || flushing || GltfRenderer.isRenderingShadowPass()
                || GltfRenderer.drawsGui() || tinted()
                || drawTarget != GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)) {
            return GltfApi.draw(handle, context);
        }
        var options = context.options();
        boolean custom = GltfMaterialRenderers.find(handle.location()) != null;
        boolean mainBuffers = GltfShaderPackCompat.isWorldSource(context.buffers());
        GltfRenderState state = model.renderState(options);
        options.transform(MODEL_VIEW.set(RenderSystem.getModelViewMatrix()).mul(context.poseStack().last().pose()));
        var coverage = custom ? GltfNodeCuller.Coverage.INSIDE : CULLER.world(model, state, MODEL_VIEW);
        if (coverage == GltfNodeCuller.Coverage.OUTSIDE || !withinDistance(model, state)) {
            GltfRenderMetrics.culled();
            return GltfDrawResult.CULLED;
        }
        if (mainBuffers && !custom && GltfOcclusion.testing() && GltfOcclusion.occluded(worldBox(model, state), camera, model.statistics().triangles())) return GltfDrawResult.CULLED;
        if (mainBuffers && GltfImpostors.enabled()
                && GltfImpostors.submit(model, options, state, MODEL_VIEW, relative(), context.packedLight(), context.packedOverlay())) {
            if (GltfInspection.recording()) GltfInspection.record(model, options, MODEL_VIEW, GltfInspection.Decision.IMPOSTOR);
            return GltfDrawResult.QUEUED;
        }
        if (custom || !mainBuffers || !GltfClientConfig.WORLD_BATCHING.get() || model.requiresCpuDeformation())
            return GltfApi.draw(handle, context);
        if (GltfRenderer.usesBufferedPbr(context.renderMode())) {
            if (!GltfRenderer.canBatch(model, options)) return GltfApi.draw(handle, context);
            if (GltfInspection.recording()) GltfInspection.record(model, options, MODEL_VIEW, GltfRenderer.decision(coverage));
            GltfRenderMetrics.submit();
            NATIVE.addWorld(model, state, MODEL_VIEW, context.packedLight(), context.packedOverlay(), options, CULLER, coverage);
            return GltfDrawResult.QUEUED;
        }
        GltfShaderPackCompat.EntityState shaderState = GltfShaderPackCompat.worldState(context.buffers());
        if (shaderState == null) return GltfApi.draw(handle, context);
        if (GltfInspection.recording()) GltfInspection.record(model, options, MODEL_VIEW, GltfRenderer.decision(coverage));
        GltfRenderRequest request = new GltfRenderRequest(handle, context);
        if (requestCount >= Math.max(1, ModMetadata.WORLD_QUEUE_LIMIT)) flush();
        REQUESTS.computeIfAbsent(shaderState, ignored -> {
            List<GltfRenderRequest> list = FREE.pollFirst();
            return list == null ? new ArrayList<>() : list;
        }).add(request);
        requestCount++;
        return GltfDrawResult.QUEUED;
    }

    private static Matrix4f relative() {
        return RELATIVE.set3x3(Platform.inverseView()).setTranslation(0, 0, 0).mul(MODEL_VIEW);
    }

    private static void relativeBox(GltfModel model, GltfRenderState state) {
        float[] box = state.box(model);
        relative().transformAab(MINIMUM.set(box[0], box[1], box[2]), MAXIMUM.set(box[3], box[4], box[5]), LOW, HIGH);
    }

    private static AABB worldBox(GltfModel model, GltfRenderState state) {
        relativeBox(model, state);
        return new AABB(LOW.x + camera.x, LOW.y + camera.y, LOW.z + camera.z, HIGH.x + camera.x, HIGH.y + camera.y, HIGH.z + camera.z);
    }

    private static boolean withinDistance(GltfModel model, GltfRenderState state) {
        double limit = GltfClientConfig.MODEL_RENDER_DISTANCE.get();
        if (limit <= 0) return true;
        relativeBox(model, state);
        double x = Math.max(LOW.x, Math.min(0, HIGH.x)), y = Math.max(LOW.y, Math.min(0, HIGH.y)), z = Math.max(LOW.z, Math.min(0, HIGH.z));
        return x * x + y * y + z * z <= limit * limit;
    }

    public static void flush() {
        if (REQUESTS.isEmpty() && NATIVE.isEmpty() || flushing) return;
        flushing = true;
        try {
            int previousTarget = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            var previousState = GltfShaderPackCompat.captureEntityState();
            try {
                GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawTarget);
                NATIVE.flush();
                for (var entry : REQUESTS.entrySet()) {
                    GltfShaderPackCompat.applyEntityState(entry.getKey());
                    try (var phase = GltfShaderPackCompat.enterPhase(entry.getKey())) {
                        GltfApi.renderBatch(entry.getValue());
                    }
                }
            } finally {
                try {
                    if (previousState != null) GltfShaderPackCompat.applyEntityState(previousState);
                } finally {
                    GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousTarget);
                }
            }
        } finally {
            releaseRequests();
            flushing = false;
        }
    }

    public static void beginFrame() {
        GltfFrame.begin();
        try {
            GltfPersistentStream.beginFrame();
        } catch (IllegalStateException failure) {
            GltfPersistentStream.disable(failure);
        }
        if (GltfShaderPackCompat.packChanged()) GltfRenderer.shaderPackChanged();
        GltfTransmission.cancelWorld();
        GltfSceneColor.trim(System.nanoTime());
        GltfShaderGeometryCache.beginFrame();
        GltfOcclusion.beginFrame();
        GltfImpostors.beginFrame();
        GltfInspection.beginFrame();
        OUTER.clear();
        reset();
    }

    public static void reset() {
        GltfBlendQueue.cancelWorld();
        NATIVE.close();
        releaseRequests();
        collecting = beforeTerrain = inLevel = false;
        camera = null;
    }

    private static void releaseRequests() {
        for (List<GltfRenderRequest> requests : REQUESTS.values()) {
            int size = requests.size();
            requests.clear();
            if (size <= 4096 && FREE.size() < 16) FREE.addLast(requests);
        }
        REQUESTS.clear();
        requestCount = 0;
    }

    static Matrix4f relativeTransform(Matrix4fc pose, Matrix3fc inverseView) {
        return new Matrix4f().set3x3(inverseView).mul(pose);
    }

    static Matrix4f worldTransform(Matrix4fc pose, Matrix3fc inverseView, Vec3 camera) {
        return new Matrix4f().translation((float) camera.x, (float) camera.y, (float) camera.z)
                .mul(relativeTransform(pose, inverseView));
    }

    public static boolean isVisible(GltfRenderContext context, GltfModel model) {
        if (GltfRenderer.isRenderingShadowPass()
                && !withinShadowDistance(model, context)) {
            GltfRenderMetrics.culled();
            return false;
        }
        if (context.frustum() == null) {
            return true;
        }
        GltfBounds bounds = model.renderBounds(context.options());
        Matrix4f transform = context.modelToWorld().mul(context.options().transformationMatrix());
        double far = Math.max(Math.abs(transform.m30()), Math.max(Math.abs(transform.m31()), Math.abs(transform.m32())));
        boolean visible = context.frustum().isVisible(bounds.transformed(transform).inflate(Math.ulp((float) far)));
        if (!visible) GltfRenderMetrics.culled();
        return visible;
    }

    private static boolean withinShadowDistance(GltfModel model, GltfRenderContext context) {
        double limit = GltfClientConfig.SHADOW_RENDER_DISTANCE.get();
        if (limit <= 0) return true;
        Matrix4f shadowView = GltfShaderPackCompat.shadowView();
        if (shadowView == null) return true;
        Matrix4f relative = new Matrix4f(shadowView).invert().mul(context.poseStack().last().pose())
                .mul(context.options().transformationMatrix());
        AABB box = model.renderBounds(context.options()).transformed(relative);
        double x = Math.max(box.minX, Math.min(0, box.maxX)), y = Math.max(box.minY, Math.min(0, box.maxY)),
                z = Math.max(box.minZ, Math.min(0, box.maxZ));
        return x * x + y * y + z * z <= limit * limit;
    }
}
