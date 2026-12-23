package me.danialisntcool.gltfapi.api.client.render;

import me.danialisntcool.gltfapi.client.gltf.GltfRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import me.danialisntcool.gltfapi.api.client.GltfApi;
import me.danialisntcool.gltfapi.api.client.GltfModelHandle;
import me.danialisntcool.gltfapi.api.client.GltfRenderContext;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import me.danialisntcool.gltfapi.client.gltf.GltfGuiIconCache;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

public class GltfItemRenderer extends BlockEntityWithoutLevelRenderer {
    private final GltfModelHandle model;

    public GltfItemRenderer(GltfModelHandle model) {
        super(Minecraft.getInstance().getBlockEntityRenderDispatcher(), Minecraft.getInstance().getEntityModels());
        this.model = model;
    }

    protected GltfModelHandle model(ItemStack stack) {
        return model;
    }

    protected boolean glint(ItemStack stack, ItemDisplayContext displayContext) {
        return stack.hasFoil();
    }

    @Override
    public void renderByItem(ItemStack stack, ItemDisplayContext displayContext, PoseStack poseStack,
                             MultiBufferSource buffers, int packedLight, int packedOverlay) {
        GltfModelHandle model = model(stack);
        GltfRenderContext context = new GltfRenderContext(
                poseStack,
                buffers,
                packedLight,
                packedOverlay,
                renderOptions(stack, displayContext));
        boolean gui = displayContext == ItemDisplayContext.GUI, glint = glint(stack, displayContext);
        // The glint follows the model right away, so the model cannot wait in a queue or an icon.
        if (gui && !glint && GltfGuiIconCache.render(model, context)) return;
        if (gui) GltfApi.renderBuffered(model, context);
        else if (glint) GltfApi.draw(model, context);
        else GltfApi.submit(model, context);
        if (glint) GltfRenderer.renderGlint(model.location(), poseStack, context.options(), buffers);
    }

    protected GltfRenderOptions renderOptions(ItemStack stack, ItemDisplayContext displayContext) {
        return GltfRenderOptions.DEFAULT;
    }
}
