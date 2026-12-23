package me.danialisntcool.gltfapi.api.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import java.util.Objects;

public final class GltfRenderContext {
    private final PoseStack poseStack;
    private final MultiBufferSource buffers;
    private final int packedLight;
    private final int packedOverlay;
    private final GltfRenderOptions options;
    private final Frustum frustum;
    private final Matrix4f modelToWorld;
    private final GltfRenderMode renderMode;

    public GltfRenderContext(PoseStack poseStack, MultiBufferSource buffers, int packedLight,
                             int packedOverlay, GltfRenderOptions options) {
        this(poseStack, buffers, packedLight, packedOverlay, options, null, null, GltfRenderMode.AUTO);
    }

    private GltfRenderContext(PoseStack poseStack, MultiBufferSource buffers, int packedLight,
                              int packedOverlay, GltfRenderOptions options,
                              Frustum frustum, Matrix4f modelToWorld, GltfRenderMode renderMode) {
        this.poseStack = Objects.requireNonNull(poseStack);
        this.buffers = Objects.requireNonNull(buffers);
        this.packedLight = packedLight;
        this.packedOverlay = packedOverlay;
        this.options = Objects.requireNonNull(options);
        this.frustum = frustum;
        this.modelToWorld = modelToWorld == null ? null : new Matrix4f(modelToWorld);
        this.renderMode = Objects.requireNonNull(renderMode);
    }

    public static GltfRenderContext create(PoseStack poseStack, MultiBufferSource buffers, int packedLight) {
        return new GltfRenderContext(poseStack, buffers, packedLight, OverlayTexture.NO_OVERLAY, GltfRenderOptions.DEFAULT);
    }

    public static GltfRenderContext create(PoseStack poseStack, MultiBufferSource buffers, int packedLight,
                                           int packedOverlay) {
        return new GltfRenderContext(poseStack, buffers, packedLight, packedOverlay, GltfRenderOptions.DEFAULT);
    }

    /** Composes a model-space socket with this context without mutating the caller's stack or culling matrix. */
    public GltfRenderContext atNode(Matrix4f socket, GltfRenderOptions childOptions) {
        Matrix4f local = options.transformationMatrix().mul(socket);
        PoseStack child = new PoseStack();
        child.last().pose().set(poseStack.last().pose()).mul(local);
        child.last().normal().set(poseStack.last().normal()).mul(new Matrix3f(local).invert().transpose());
        Matrix4f world = modelToWorld == null ? null : new Matrix4f(modelToWorld).mul(local);
        return new GltfRenderContext(child, buffers, packedLight, packedOverlay, childOptions, frustum, world, renderMode);
    }

    public GltfRenderContext withOptions(GltfRenderOptions options) {
        return new GltfRenderContext(poseStack, buffers, packedLight, packedOverlay,
                options, frustum, modelToWorld, renderMode);
    }

    public GltfRenderContext withCulling(Frustum frustum, Matrix4f modelToWorld) {
        return new GltfRenderContext(poseStack, buffers, packedLight, packedOverlay,
                options, Objects.requireNonNull(frustum), Objects.requireNonNull(modelToWorld), renderMode);
    }

    public GltfRenderContext withRenderMode(GltfRenderMode renderMode) {
        return new GltfRenderContext(poseStack, buffers, packedLight, packedOverlay,
                options, frustum, modelToWorld, renderMode);
    }

    public GltfRenderMode renderMode() {
        return renderMode;
    }

    public PoseStack poseStack() {
        return poseStack;
    }

    public MultiBufferSource buffers() {
        return buffers;
    }

    public int packedLight() {
        return packedLight;
    }

    public int packedOverlay() {
        return packedOverlay;
    }

    public GltfRenderOptions options() {
        return options;
    }

    public Frustum frustum() {
        return frustum;
    }

    public Matrix4f modelToWorld() {
        return modelToWorld == null ? null : new Matrix4f(modelToWorld);
    }

    GltfRenderContext withBuffers(MultiBufferSource buffers) {
        return new GltfRenderContext(poseStack, buffers, packedLight, packedOverlay,
                options, frustum, modelToWorld, renderMode);
    }

    GltfRenderContext snapshot(PoseStack pose, GltfRenderOptions options) {
        return new GltfRenderContext(pose, buffers, packedLight, packedOverlay, options, frustum, modelToWorld, renderMode);
    }
}
