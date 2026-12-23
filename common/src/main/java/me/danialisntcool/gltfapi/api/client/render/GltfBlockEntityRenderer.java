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

    protected GltfScreenLod.Selector levelOfDetail(T blockEntity) {
        return null;
    }

    protected void renderExtras(T blockEntity, GltfRenderContext context) {
    }

    @Override
    public void render(T blockEntity, float partialTick, PoseStack poseStack, MultiBufferSource buffers,
                       int packedLight, int packedOverlay) {
        var context = new GltfRenderContext(poseStack, buffers, packedLight, packedOverlay, frameOptions(blockEntity, partialTick));
        var levels = levelOfDetail(blockEntity);
        if (levels == null) GltfApi.submit(model(blockEntity), context);
        else GltfApi.renderLod(levels, context);
        renderExtras(blockEntity, context);
    }

    private long lastFrame = -1;
    private net.minecraft.core.BlockPos lastPosition;
    private int lastIdentity;
    private float lastPartialTick;
    private GltfRenderOptions lastOptions;

    // Minecraft asks for the bounds before it draws, and the pose is the same.
    private GltfRenderOptions frameOptions(T blockEntity, float partialTick) {
        long frame = me.danialisntcool.gltfapi.client.gltf.GltfFrame.index();
        if (frame != lastFrame || partialTick != lastPartialTick || System.identityHashCode(blockEntity) != lastIdentity
                || !blockEntity.getBlockPos().equals(lastPosition)) {
            lastOptions = renderOptions(blockEntity, partialTick);
            lastFrame = frame;
            lastPartialTick = partialTick;
            lastIdentity = System.identityHashCode(blockEntity);
            lastPosition = blockEntity.getBlockPos();
        }
        return lastOptions;
    }

    protected GltfRenderOptions renderOptions(T blockEntity, float partialTick) {
        return GltfRenderOptions.DEFAULT;
    }

    public net.minecraft.world.phys.AABB renderBounds(T blockEntity, float partialTick) {
        GltfRenderOptions options = frameOptions(blockEntity, partialTick);
        var position = blockEntity.getBlockPos();
        return GltfApi.bounds(model(blockEntity), options)
                .map(bounds -> bounds.transformed(options.transformationMatrix()).move(position))
                .orElseGet(() -> new net.minecraft.world.phys.AABB(position));
    }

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
