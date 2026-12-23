package me.danialisntcool.gltfapi.api.client.render;

import me.danialisntcool.gltfapi.client.platform.Platform;
import me.danialisntcool.gltfapi.api.client.GltfScreenLod;
import com.mojang.blaze3d.vertex.PoseStack;
import me.danialisntcool.gltfapi.api.client.GltfApi;
import me.danialisntcool.gltfapi.api.client.GltfModelHandle;
import me.danialisntcool.gltfapi.api.client.GltfRenderContext;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.world.level.block.entity.BlockEntity;

public abstract class GltfBlockEntityRenderer<T extends BlockEntity> implements BlockEntityRenderer<T> {
    private final GltfModelHandle model;

    protected GltfBlockEntityRenderer(GltfModelHandle model) {
        this.model = model;
    }

    protected GltfModelHandle model(T blockEntity) {
        return model;
    }

    // Keep one selector per block entity. Null draws the model above at every distance.
    protected GltfScreenLod.Selector levelOfDetail(T blockEntity) {
        return null;
    }

    protected void renderExtras(T blockEntity, GltfRenderContext context) {
    }

    @Override
    public void render(T blockEntity, float partialTick, PoseStack poseStack, MultiBufferSource buffers,
                       int packedLight, int packedOverlay) {
        var context = new GltfRenderContext(poseStack, buffers, packedLight, packedOverlay, renderOptions(blockEntity, partialTick));
        var levels = levelOfDetail(blockEntity);
        if (levels == null) GltfApi.submit(model(blockEntity), context);
        else GltfApi.renderLod(levels, context);
        renderExtras(blockEntity, context);
    }

    protected GltfRenderOptions renderOptions(T blockEntity, float partialTick) {
        return GltfRenderOptions.DEFAULT;
    }

    public net.minecraft.world.phys.AABB renderBounds(T blockEntity, float partialTick) {
        GltfRenderOptions options = renderOptions(blockEntity, partialTick);
        var position = blockEntity.getBlockPos();
        return GltfApi.bounds(model(blockEntity), options)
                .map(bounds -> bounds.transformed(options.transformationMatrix()).move(position))
                .orElseGet(() -> new net.minecraft.world.phys.AABB(position));
    }

    // NeoForge asks the renderer for this box. On Forge the block entity has to supply it.
    public net.minecraft.world.phys.AABB getRenderBoundingBox(T blockEntity) {
        return renderBounds(blockEntity, Platform.partialTick());
    }

    @Override
    public boolean shouldRender(T blockEntity, net.minecraft.world.phys.Vec3 camera) {
        var bounds = renderBounds(blockEntity, Platform.partialTick());
        double distance = getViewDistance();
        double configured = me.danialisntcool.gltfapi.client.GltfClientConfig.MODEL_RENDER_DISTANCE.get();
        if (configured > 0) distance = Math.min(distance, configured);
        boolean visible = camera.distanceToSqr(Math.max(bounds.minX, Math.min(camera.x, bounds.maxX)),
                Math.max(bounds.minY, Math.min(camera.y, bounds.maxY)),
                Math.max(bounds.minZ, Math.min(camera.z, bounds.maxZ))) < distance * distance;
        if (!visible) me.danialisntcool.gltfapi.client.gltf.GltfRenderMetrics.culled();
        return visible;
    }
}
