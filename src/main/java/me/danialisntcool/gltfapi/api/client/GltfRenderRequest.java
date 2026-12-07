package me.danialisntcool.gltfapi.api.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import java.util.Objects;

@OnlyIn(Dist.CLIENT)
public record GltfRenderRequest(GltfModelHandle model, GltfRenderContext context) {
    public GltfRenderRequest {
        Objects.requireNonNull(model);
        Objects.requireNonNull(context);
        PoseStack poseStack = new PoseStack();
        poseStack.last().pose().set(context.poseStack().last().pose());
        poseStack.last().normal().set(context.poseStack().last().normal());
        GltfRenderOptions options = context.options();
        GltfNodeRotationOffsets rotations = options.nodeRotationOffsets().snapshot();
        if (rotations != options.nodeRotationOffsets()) options = options.withNodeRotationOffsets(rotations);
        context = context.snapshot(poseStack, options);
    }
}
