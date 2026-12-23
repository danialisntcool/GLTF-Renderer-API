package me.danialisntcool.gltfapi.api.client.render;

import me.danialisntcool.gltfapi.client.platform.Platform;
import me.danialisntcool.gltfapi.api.client.GltfScreenLod;
import com.mojang.blaze3d.vertex.PoseStack;
import me.danialisntcool.gltfapi.api.client.GltfAnimationLod;
import me.danialisntcool.gltfapi.api.client.GltfApi;
import me.danialisntcool.gltfapi.api.client.GltfModelHandle;
import me.danialisntcool.gltfapi.api.client.GltfRenderContext;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import me.danialisntcool.gltfapi.client.gltf.GltfRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.OutlineBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;

public abstract class GltfEntityRenderer<T extends Entity> extends EntityRenderer<T> {
    private final GltfModelHandle model;

    protected GltfEntityRenderer(EntityRendererProvider.Context context, GltfModelHandle model) {
        super(context);
        this.model = model;
    }

    protected GltfModelHandle model(T entity) {
        return model;
    }

    protected GltfScreenLod.Selector levelOfDetail(T entity) {
        return null;
    }

    protected void renderExtras(T entity, GltfRenderContext context) {
    }

    @Override
    public void render(T entity, float yaw, float partialTick, PoseStack poseStack,
                       MultiBufferSource buffers, int packedLight) {
        GltfModelHandle model = model(entity);
        var levels = levelOfDetail(entity);
        Minecraft client = Minecraft.getInstance();
        boolean glowing = !GltfRenderer.isRenderingShadowPass() && client.shouldEntityAppearGlowing(entity)
                && !GltfRenderer.drawsGui();
        boolean visible = !entity.isInvisible();
        if (visible || glowing) {
            var options = sampledOptions(entity, yaw, partialTick);
            if (visible) {
                MultiBufferSource body = buffers instanceof OutlineBufferSource
                        ? client.renderBuffers().bufferSource() : buffers;
                var context = new GltfRenderContext(poseStack, body, packedLight, packedOverlay(entity, partialTick), options);
                if (levels != null) GltfApi.renderLod(levels, context);
                else if (glowing) GltfApi.draw(model, context);
                else GltfApi.submit(model, context);
                renderExtras(entity, new GltfRenderContext(poseStack, buffers, packedLight, context.packedOverlay(), options));
            }
            if (glowing) {
                if (levels != null) model = levels.visibleModel();
                var outline = client.renderBuffers().outlineBufferSource();
                int color = entity.getTeamColor();
                outline.setColor(color >> 16 & 255, color >> 8 & 255, color & 255, 255);
                GltfRenderer.renderOutline(model.location(), poseStack, options, outline);
            }
        }
        super.render(entity, yaw, partialTick, poseStack, buffers, packedLight);
        Platform.drawLeash(entity, partialTick, poseStack, buffers);
    }

    @Override
    protected boolean shouldShowName(T entity) {
        return super.shouldShowName(entity) && (!(entity instanceof LivingEntity living) || nameIsVisible(living));
    }

    private boolean nameIsVisible(LivingEntity entity) {
        var client = Minecraft.getInstance();
        double range = entity.isDiscrete() ? 32 : 64;
        if (client.player == null || entityRenderDispatcher.distanceToSqr(entity) >= range * range) return false;
        boolean seen = !entity.isInvisibleTo(client.player);
        var team = entity.getTeam();
        if (team != null) {
            var own = client.player.getTeam();
            switch (team.getNameTagVisibility()) {
                case ALWAYS -> {
                    return seen;
                }
                case NEVER -> {
                    return false;
                }
                case HIDE_FOR_OTHER_TEAMS -> {
                    return own == null ? seen : team.isAlliedTo(own) && (team.canSeeFriendlyInvisibles() || seen);
                }
                case HIDE_FOR_OWN_TEAM -> {
                    return own == null ? seen : !team.isAlliedTo(own) && seen;
                }
            }
        }
        return Minecraft.renderNames() && entity != client.getCameraEntity() && seen && !entity.isVehicle();
    }

    protected int packedOverlay(T entity, float partialTick) {
        return entity instanceof LivingEntity living
                ? LivingEntityRenderer.getOverlayCoords(living, 0) : OverlayTexture.NO_OVERLAY;
    }

    protected GltfRenderOptions renderOptions(T entity, float yaw, float partialTick) {
        return GltfRenderOptions.DEFAULT;
    }

    protected GltfAnimationLod animationLod(T entity) {
        return me.danialisntcool.gltfapi.client.GltfClientConfig.ADAPTIVE_ANIMATION.get()
                ? GltfAnimationLod.SCREEN_SPACE : GltfAnimationLod.FULL_RATE;
    }

    private java.util.UUID lastEntity;
    private float lastYaw, lastPartialTick;
    private long lastFrame = -1;
    private GltfRenderOptions lastOptions;

    private GltfRenderOptions sampledOptions(T entity, float yaw, float partialTick) {
        long frame = me.danialisntcool.gltfapi.client.gltf.GltfFrame.index();
        if (entity.getUUID().equals(lastEntity) && yaw == lastYaw && partialTick == lastPartialTick && frame == lastFrame) return lastOptions;
        lastOptions = sampleOptions(entity, yaw, partialTick);
        lastEntity = entity.getUUID();
        lastYaw = yaw;
        lastPartialTick = partialTick;
        lastFrame = frame;
        return lastOptions;
    }

    private GltfRenderOptions sampleOptions(T entity, float yaw, float partialTick) {
        GltfRenderOptions options = renderOptions(entity, yaw, partialTick);
        if (!options.animated()) return options;
        GltfAnimationLod lod = animationLod(entity);
        if (lod == GltfAnimationLod.FULL_RATE) return options;
        double distance = Math.sqrt(entityRenderDispatcher.distanceToSqr(entity));
        if (lod != GltfAnimationLod.SCREEN_SPACE) return lod.sample(options, distance);
        var stats = model(entity).statistics().orElse(null);
        if (stats == null) return options;
        var client = Minecraft.getInstance();
        // Use camera FOV for both passes so shadow projection never changes the sampled pose.
        double focalLength = client.getWindow().getHeight() * 0.5 / Math.tan(Math.toRadians(client.options.fov().get()) * 0.5);
        return GltfAnimationLod.sampleProjected(options, stats.projectedDiameter(options.scale(), distance, focalLength));
    }

    @Override
    public boolean shouldRender(T entity, net.minecraft.client.renderer.culling.Frustum frustum,
                                double cameraX, double cameraY, double cameraZ) {
        if (!entity.shouldRender(cameraX, cameraY, cameraZ)) return false;
        if (entity.noCulling) return true;
        float partial = Platform.partialTick();
        float yaw = net.minecraft.util.Mth.lerp(partial, entity.yRotO, entity.getYRot());
        GltfRenderOptions options = sampledOptions(entity, yaw, partial);
        var offset = getRenderOffset(entity, partial);
        // Positions stay in double precision, a float is off by half a block far from the origin.
        var position = entity.getPosition(partial).add(offset);
        boolean visible = GltfApi.bounds(model(entity), options).map(bounds -> frustum.isVisible(
                bounds.transformed(options.transformationMatrix()).move(position).inflate(0.01))).orElse(true)
                || Platform.showsLeash(entity, frustum);
        if (!visible) me.danialisntcool.gltfapi.client.gltf.GltfRenderMetrics.culled();
        return visible;
    }

    @Override
    public abstract ResourceLocation getTextureLocation(T entity);
}
