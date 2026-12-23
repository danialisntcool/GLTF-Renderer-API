package me.danialisntcool.gltfapi.api.client;

import net.minecraft.client.renderer.OutlineBufferSource;
import com.mojang.logging.LogUtils;
import me.danialisntcool.gltfapi.GltfRendererApi;
import me.danialisntcool.gltfapi.client.gltf.GltfFrame;
import me.danialisntcool.gltfapi.client.gltf.GltfInspection;
import me.danialisntcool.gltfapi.client.gltf.GltfMaterial;
import me.danialisntcool.gltfapi.client.gltf.GltfModel;
import me.danialisntcool.gltfapi.client.gltf.GltfModelManager;
import me.danialisntcool.gltfapi.client.gltf.GltfRenderer;
import me.danialisntcool.gltfapi.client.gltf.GltfCompatibleBatch;
import me.danialisntcool.gltfapi.client.gltf.GltfNativeBatch;
import me.danialisntcool.gltfapi.client.gltf.GltfBlendQueue;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.client.renderer.culling.Frustum;
import org.joml.Matrix4f;
import org.slf4j.Logger;

import java.util.Objects;
import java.util.Optional;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public final class GltfApi {
    private static final Logger LOGGER = LogUtils.getLogger();

    private GltfApi() {
    }

    public static GltfTextureStats textureStats() {
        return GltfModelManager.getInstance().textureStats();
    }

    public static GltfModelHandle model(ResourceLocation location) {
        return new GltfModelHandle(Objects.requireNonNull(location));
    }

    public static boolean isLoaded(GltfModelHandle handle) {
        return GltfModelManager.getInstance().getModel(handle.location()).isPresent();
    }

    public static Optional<GltfModelStatistics> statistics(GltfModelHandle handle) {
        return GltfModelManager.getInstance().getModel(handle.location()).map(GltfModel::statistics);
    }

    public static Optional<GltfBounds> bounds(GltfModelHandle handle) {
        return statistics(handle).map(statistics -> new GltfBounds(statistics.minimum(), statistics.maximum()));
    }

    public static Optional<GltfBounds> bounds(GltfModelHandle handle, GltfRenderOptions options) {
        return GltfModelManager.getInstance().getModel(handle.location()).map(model -> model.renderBounds(options));
    }

    public static boolean isVisible(GltfModelHandle handle, Frustum frustum, Matrix4f modelToWorld,
                                    GltfRenderOptions options) {
        Objects.requireNonNull(frustum);
        Objects.requireNonNull(modelToWorld);
        Objects.requireNonNull(options);
        return bounds(handle, options).map(bounds -> frustum.isVisible(bounds.transformed(
                new Matrix4f(modelToWorld).mul(options.transformationMatrix())))).orElse(false);
    }

    public static boolean renderLod(GltfLodGroup lodGroup, float distance, GltfRenderContext context) {
        Objects.requireNonNull(lodGroup);
        return renderWorld(lodGroup.select(distance), context);
    }

    public static double projectedPixels(GltfModelHandle handle, GltfRenderContext context) {
        GltfModel model = GltfModelManager.getInstance().findModel(handle.location());
        if (model == null) return 0;
        return GltfFrame.projectedPixels(model.renderBounds(context.options()),
                new Matrix4f(context.poseStack().last().pose()).mul(context.options().transformationMatrix()));
    }

    public static boolean renderLod(GltfScreenLod.Selector selector, GltfRenderContext context) {
        Objects.requireNonNull(selector);
        var lod = selector.lod();
        if (GltfRenderer.isRenderingShadowPass()) return renderWorld(lod.loaded(selector.shadowModel()), context);
        selector.update(projectedPixels(lod.loaded(lod.levels().get(0).model()), context));
        GltfInspection.level(selector.level());
        try {
            float share = selector.transition();
            GltfModelHandle model = lod.loaded(selector.model());
            if (share == 0 || context.options().dissolve() != 0) return renderWorld(model, context);
            GltfModelHandle previous = lod.loaded(selector.previousModel());
            if (previous.equals(model)) return renderWorld(model, context);
            boolean drawn = renderWorld(previous, context.withOptions(context.options().withDissolve(-share)));
            return renderWorld(model, context.withOptions(context.options().withDissolve(share))) | drawn;
        } finally {
            GltfInspection.level(-1);
        }
    }

    public static CompletableFuture<GltfReloadResult> reload(GltfModelHandle handle) {
        return GltfModelManager.getInstance().reloadModel(handle.location());
    }

    public static CompletableFuture<GltfValidationReport> validate(GltfModelHandle handle) {
        return GltfModelManager.getInstance().validate(handle.location());
    }

    public static Optional<String> loadFailure(GltfModelHandle handle) {
        return GltfModelManager.getInstance().getFailure(handle.location());
    }

    public static List<String> animationNames(GltfModelHandle handle) {
        return GltfModelManager.getInstance().getModel(handle.location())
                .map(GltfModel::animationNames)
                .orElseGet(List::of);
    }

    public static Map<String, GltfAnimationClip> animationClips(GltfModelHandle handle) {
        return GltfModelManager.getInstance().getModel(handle.location())
                .map(GltfModel::animationClips)
                .orElseGet(Map::of);
    }

    public static List<String> sceneNames(GltfModelHandle handle) {
        return GltfModelManager.getInstance().getModel(handle.location())
                .map(GltfModel::sceneNames)
                .orElseGet(List::of);
    }

    public static List<String> nodeNames(GltfModelHandle handle) {
        return GltfModelManager.getInstance().getModel(handle.location())
                .map(GltfModel::nodeNames)
                .orElseGet(List::of);
    }

    public static List<String> materialNames(GltfModelHandle handle) {
        return GltfModelManager.getInstance().getModel(handle.location()).map(GltfModel::materialNames).orElseGet(List::of);
    }

    public static List<String> variantNames(GltfModelHandle handle) {
        return GltfModelManager.getInstance().getModel(handle.location()).map(GltfModel::variantNames).orElseGet(List::of);
    }

    public static Optional<GltfMaterial> material(GltfModelHandle handle, int index) {
        return GltfModelManager.getInstance().getModel(handle.location()).flatMap(model -> model.material(index));
    }

    public static Optional<Matrix4f> nodeTransform(GltfModelHandle handle, String node, GltfRenderOptions options) {
        return GltfModelManager.getInstance().getModel(handle.location()).flatMap(model -> model.nodeTransform(node, options));
    }

    public static Optional<Matrix4f> nodeTransform(GltfModelHandle handle, int node, GltfRenderOptions options) {
        return GltfModelManager.getInstance().getModel(handle.location()).flatMap(model -> model.nodeTransform(node, options));
    }

    public static Optional<GltfRenderRequest> attachment(GltfModelHandle parent, GltfRenderContext context,
                                                          String node, GltfModelHandle child, GltfRenderOptions options) {
        return nodeTransform(parent, node, context.options())
                .map(socket -> new GltfRenderRequest(child, context.atNode(socket, options)));
    }

    public static Optional<GltfRenderRequest> attachment(GltfModelHandle parent, GltfRenderContext context,
                                                          int node, GltfModelHandle child, GltfRenderOptions options) {
        return nodeTransform(parent, node, context.options())
                .map(socket -> new GltfRenderRequest(child, context.atNode(socket, options)));
    }

    public static boolean renderAttached(GltfModelHandle parent, GltfRenderContext context, String node,
                                         GltfModelHandle child, GltfRenderOptions options) {
        var socket = nodeTransform(parent, node, context.options());
        return socket.isPresent() && renderWorld(child, context.atNode(socket.get(), options));
    }

    public static GltfDrawResult draw(GltfModelHandle handle, GltfRenderContext context) {
        return drawInternal(handle, context, false);
    }

    public static GltfDrawResult submit(GltfModelHandle handle, GltfRenderContext context) {
        long start = me.danialisntcool.gltfapi.client.gltf.GltfRenderMetrics.beginSubmission();
        try {
            return me.danialisntcool.gltfapi.client.gltf.GltfWorldQueue.submitModel(handle, splitOutline(handle, context));
        } finally {
            me.danialisntcool.gltfapi.client.gltf.GltfRenderMetrics.endSubmission(start);
        }
    }

    public static boolean render(GltfModelHandle handle, GltfRenderContext context) {
        return draw(handle, context).visible();
    }

    public static boolean renderBuffered(GltfModelHandle handle, GltfRenderContext context) {
        return drawInternal(handle, context, true).visible();
    }

    public static boolean renderWorld(GltfModelHandle handle, GltfRenderContext context) {
        return submit(handle, context).visible();
    }

    private static GltfRenderContext splitOutline(GltfModelHandle handle, GltfRenderContext context) {
        if (!(context.buffers() instanceof OutlineBufferSource outlines)) return context;
        if (!GltfRenderer.isRenderingShadowPass()) GltfRenderer.renderOutline(handle.location(), context.poseStack(), context.options(), outlines);
        return context.withBuffers(GltfRenderer.worldBuffers());
    }

    private static GltfDrawResult drawInternal(GltfModelHandle handle, GltfRenderContext context, boolean buffered) {
        long start = me.danialisntcool.gltfapi.client.gltf.GltfRenderMetrics.beginSubmission();
        try {
            me.danialisntcool.gltfapi.client.gltf.GltfRenderMetrics.submit();
            GltfModel model = GltfModelManager.getInstance().findModel(handle.location());
            if (model == null) return GltfDrawResult.NOT_LOADED;
            context = splitOutline(handle, context);
            return me.danialisntcool.gltfapi.client.gltf.GltfWorldQueue.isVisible(context, model) && draw(model, context, buffered, "model ") ? GltfDrawResult.DRAWN : GltfDrawResult.CULLED;
        } finally {
            me.danialisntcool.gltfapi.client.gltf.GltfRenderMetrics.endSubmission(start);
        }
    }

    private static boolean draw(GltfModel model, GltfRenderContext context, boolean buffered, String subject) {
        context.poseStack().pushPose();
        try {
            context.options().apply(context.poseStack());
            if (buffered) {
                return GltfRenderer.drawBuffered(
                        model,
                        context.poseStack(),
                        context.buffers(),
                        context.packedLight(),
                        context.packedOverlay(),
                        context.options(), context.renderMode());
            } else {
                return GltfRenderer.draw(
                        model,
                        context.poseStack(),
                        context.buffers(),
                        context.packedLight(),
                        context.packedOverlay(),
                        context.options(), context.renderMode());
            }
        } catch (RuntimeException | LinkageError exception) {
            throw renderFailure(subject + model.location(), exception);
        } finally {
            context.poseStack().popPose();
        }
    }

    public static int renderBatch(Iterable<GltfRenderRequest> requests) {
        long start = me.danialisntcool.gltfapi.client.gltf.GltfRenderMetrics.beginSubmission();
        try {
            return renderBatchInternal(requests);
        } finally {
            me.danialisntcool.gltfapi.client.gltf.GltfRenderMetrics.endSubmission(start);
        }
    }

    private static int renderBatchInternal(Iterable<GltfRenderRequest> requests) {
        Objects.requireNonNull(requests);
        try (GltfBlendQueue blends = GltfBlendQueue.beginBatch();
             GltfCompatibleBatch batch = new GltfCompatibleBatch(GltfRenderer.isRenderingShadowPass());
             GltfNativeBatch nativeBatch = new GltfNativeBatch()) {
            int rendered = 0;
            for (GltfRenderRequest request : requests) {
                me.danialisntcool.gltfapi.client.gltf.GltfRenderMetrics.submit();
                GltfModel model = GltfModelManager.getInstance().findModel(request.model().location());
                if (model == null || !me.danialisntcool.gltfapi.client.gltf.GltfWorldQueue.isVisible(request.context(), model)) {
                    continue;
                }
                GltfRenderContext context = splitOutline(request.model(), request.context());
                if (!GltfRenderer.usesCompatibilityPath(context.renderMode())
                        || GltfRenderer.dissolvesNatively(context.options(), context.renderMode())) {
                    if (GltfRenderer.canBatch(model, context.options())) {
                        Matrix4f transform = new Matrix4f(context.poseStack().last().pose())
                                .mul(context.options().transformationMatrix());
                        if (nativeBatch.submit(model, transform, context.packedLight(),
                                context.packedOverlay(), context.options())) rendered++;
                    } else if (draw(model, context, false, "model ")) {
                        rendered++;
                    }
                    continue;
                }
                context.poseStack().pushPose();
                try {
                    context.options().apply(context.poseStack());
                    if (batch.submit(model, context.poseStack().last().pose(),
                            context.poseStack().last().normal(), context.buffers(),
                            context.packedLight(), context.packedOverlay(), context.options(), context.renderMode())) rendered++;
                } catch (RuntimeException | LinkageError exception) {
                    throw renderFailure("model " + request.model().location() + " in a batch", exception);
                } finally {
                    context.poseStack().popPose();
                }
            }
            nativeBatch.flush();
            batch.flush();
            blends.flush();
            return rendered;
        } catch (RuntimeException | LinkageError exception) {
            throw renderFailure("model batch", exception);
        }
    }

    public static void renderRequired(GltfModelHandle handle, GltfRenderContext context) {
        long start = me.danialisntcool.gltfapi.client.gltf.GltfRenderMetrics.beginSubmission();
        try {
            me.danialisntcool.gltfapi.client.gltf.GltfRenderMetrics.submit();
            renderRequiredInternal(handle, context);
        } finally {
            me.danialisntcool.gltfapi.client.gltf.GltfRenderMetrics.endSubmission(start);
        }
    }

    private static void renderRequiredInternal(GltfModelHandle handle, GltfRenderContext context) {
        GltfModel model = GltfModelManager.getInstance().requireModel(handle.location());
        if (!me.danialisntcool.gltfapi.client.gltf.GltfWorldQueue.isVisible(context, model)) {
            return;
        }
        draw(model, splitOutline(handle, context), false, "required model ");
    }

    private static IllegalStateException renderFailure(String subject, Throwable cause) {
        String message = "Failed to render glTF " + subject + " | Support: " + GltfRendererApi.SUPPORT_URL;
        LOGGER.error(message, cause);
        return new IllegalStateException(message, cause);
    }
}
