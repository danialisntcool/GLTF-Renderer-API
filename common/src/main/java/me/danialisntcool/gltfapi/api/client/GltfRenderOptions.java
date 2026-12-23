package me.danialisntcool.gltfapi.api.client;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Matrix4f;

public record GltfRenderOptions(
        Vector3f translation,
        Quaternionf rotation,
        Vector3f scale,
        String animation,
        float animationTimeSeconds,
        String scene,
        GltfNodeRotationOffsets nodeRotationOffsets,
        GltfAnimationPose animationPose,
        GltfNodeOverrides nodes,
        GltfAppearance appearance,
        float dissolve
) {
    public GltfRenderOptions(Vector3f translation, Quaternionf rotation, Vector3f scale,
                             String animation, float animationTimeSeconds, String scene,
                             GltfNodeRotationOffsets nodeRotationOffsets, GltfAnimationPose animationPose,
                             GltfNodeOverrides nodes, GltfAppearance appearance) {
        this(translation, rotation, scale, animation, animationTimeSeconds, scene, nodeRotationOffsets, animationPose,
                nodes, appearance, 0);
    }
    public static final GltfRenderOptions DEFAULT = new GltfRenderOptions(
            new Vector3f(),
            new Quaternionf(),
            new Vector3f(1.0F),
            null,
            0.0F,
            null,
            GltfNodeRotationOffsets.empty());

    public GltfRenderOptions(Vector3f translation, Quaternionf rotation, Vector3f scale, GltfAnimationPose pose) {
        this(translation, rotation, scale, null, 0, null, GltfNodeRotationOffsets.empty(), pose);
    }

    public GltfRenderOptions(Vector3f translation, Quaternionf rotation, Vector3f scale,
                             String animation, float animationTimeSeconds, String scene) {
        this(translation, rotation, scale, animation, animationTimeSeconds, scene,
                GltfNodeRotationOffsets.empty());
    }

    public GltfRenderOptions(Vector3f translation, Quaternionf rotation, Vector3f scale,
                             String animation, float animationTimeSeconds) {
        this(translation, rotation, scale, animation, animationTimeSeconds, null);
    }

    public GltfRenderOptions(Vector3f translation, Quaternionf rotation, Vector3f scale,
                             String animation, float animationTimeSeconds, String scene,
                             GltfNodeRotationOffsets nodeRotationOffsets) {
        this(translation, rotation, scale, animation, animationTimeSeconds, scene, nodeRotationOffsets, null);
    }

    public GltfRenderOptions(Vector3f translation, Quaternionf rotation, Vector3f scale,
                             String animation, float animationTimeSeconds, String scene,
                             GltfNodeRotationOffsets nodeRotationOffsets, GltfAnimationPose animationPose) {
        this(translation, rotation, scale, animation, animationTimeSeconds, scene, nodeRotationOffsets, animationPose,
                GltfNodeOverrides.NONE, GltfAppearance.DEFAULT);
    }

    public GltfRenderOptions {
        java.util.Objects.requireNonNull(nodes);
        if (!(dissolve > -1 && dissolve < 1)) throw new IllegalArgumentException("Dissolve must be between -1 and 1");
        if (GltfAppearance.DEFAULT.equals(appearance)) appearance = GltfAppearance.DEFAULT;
        java.util.Objects.requireNonNull(appearance);
        if (animationPose != null && animation != null) throw new IllegalArgumentException("Select one animation source");
        if (animationPose != null && animationPose.layers().isEmpty()) animationPose = null;
        translation = new Vector3f(translation);
        rotation = new Quaternionf(rotation);
        scale = new Vector3f(scale);
        nodeRotationOffsets = java.util.Objects.requireNonNull(nodeRotationOffsets);
    }

    @Override
    public Vector3f translation() {
        return new Vector3f(translation);
    }

    @Override
    public Quaternionf rotation() {
        return new Quaternionf(rotation);
    }

    @Override
    public Vector3f scale() {
        return new Vector3f(scale);
    }

    public GltfRenderOptions withAnimation(String animation, float timeSeconds) {
        return new GltfRenderOptions(translation, rotation, scale, animation, timeSeconds, scene, nodeRotationOffsets, null, nodes, appearance, dissolve);
    }

    public GltfRenderOptions withPose(GltfAnimationPose pose) {
        return new GltfRenderOptions(translation, rotation, scale, null, 0, scene, nodeRotationOffsets, pose, nodes, appearance, dissolve);
    }

    public boolean animated() {
        return animation != null || animationPose != null;
    }

    public GltfRenderOptions withTransform(Vector3f translation, Quaternionf rotation, Vector3f scale) {
        return new GltfRenderOptions(translation, rotation, scale, animation, animationTimeSeconds, scene,
                nodeRotationOffsets, animationPose, nodes, appearance, dissolve);
    }

    public GltfRenderOptions withScene(String scene) {
        return new GltfRenderOptions(translation, rotation, scale, animation, animationTimeSeconds, scene,
                nodeRotationOffsets, animationPose, nodes, appearance, dissolve);
    }

    public GltfRenderOptions withNodeRotationOffsets(GltfNodeRotationOffsets nodeRotationOffsets) {
        return new GltfRenderOptions(translation, rotation, scale, animation, animationTimeSeconds, scene,
                nodeRotationOffsets, animationPose, nodes, appearance, dissolve);
    }

    public GltfRenderOptions withNodes(GltfNodeOverrides nodes) {
        return new GltfRenderOptions(translation, rotation, scale, animation, animationTimeSeconds, scene,
                nodeRotationOffsets, animationPose, nodes, appearance, dissolve);
    }

    public GltfRenderOptions withAppearance(GltfAppearance appearance) {
        return new GltfRenderOptions(translation, rotation, scale, animation, animationTimeSeconds, scene,
                nodeRotationOffsets, animationPose, nodes, appearance, dissolve);
    }

    // 0.3 keeps 30% of the pixels and -0.3 keeps the other 70%. Shader packs draw only the larger share, undithered.
    public GltfRenderOptions withDissolve(float dissolve) {
        return new GltfRenderOptions(translation, rotation, scale, animation, animationTimeSeconds, scene,
                nodeRotationOffsets, animationPose, nodes, appearance, dissolve);
    }

    void apply(PoseStack poseStack) {
        poseStack.translate(translation.x, translation.y, translation.z);
        poseStack.mulPose(rotation);
        poseStack.scale(scale.x, scale.y, scale.z);
    }

    public Matrix4f transformationMatrix() {
        return new Matrix4f().translation(translation).rotate(rotation).scale(scale);
    }

    public Matrix4f transform(Matrix4f target) {
        if (translation.x != 0 || translation.y != 0 || translation.z != 0) target.translate(translation);
        if (rotation.x != 0 || rotation.y != 0 || rotation.z != 0) target.rotate(rotation);
        return scale.x == 1 && scale.y == 1 && scale.z == 1 ? target : target.scale(scale);
    }
}
