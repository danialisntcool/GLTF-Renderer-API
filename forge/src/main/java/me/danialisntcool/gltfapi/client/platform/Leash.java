package me.danialisntcool.gltfapi.client.platform;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

final class Leash {
    private static final int PIECES = 24;
    private static final float WIDTH = 0.025F;

    private Leash() {
    }

    static void draw(Mob mob, Entity holder, float partialTick, PoseStack stack, MultiBufferSource buffers) {
        double turn = Math.toRadians(Mth.lerp(partialTick, mob.yBodyRotO, mob.yBodyRot)) + Math.PI / 2;
        Vec3 collar = mob.getLeashOffset(partialTick);
        Vec3 start = new Vec3(Math.cos(turn) * collar.z + Math.sin(turn) * collar.x, collar.y, Math.sin(turn) * collar.z - Math.cos(turn) * collar.x);
        Vec3 rope = holder.getRopeHoldPosition(partialTick).subtract(mob.getPosition(partialTick)).subtract(start);
        double flat = Math.max(1e-4, Math.sqrt(rope.x * rope.x + rope.z * rope.z));
        float sideX = (float) (rope.z / flat * WIDTH / 2), sideZ = (float) (rope.x / flat * WIDTH / 2);
        int[] near = light(mob, partialTick), far = light(holder, partialTick);
        stack.pushPose();
        stack.translate(start.x, start.y, start.z);
        Matrix4f pose = stack.last().pose();
        VertexConsumer output = buffers.getBuffer(RenderType.leash());
        for (int piece = 0; piece <= PIECES; piece++) point(output, pose, rope, sideX, sideZ, WIDTH, piece, false, near, far);
        for (int piece = PIECES; piece >= 0; piece--) point(output, pose, rope, sideX, sideZ, 0, piece, true, near, far);
        stack.popPose();
    }

    private static int[] light(Entity entity, float partialTick) {
        BlockPos eyes = BlockPos.containing(entity.getEyePosition(partialTick));
        return new int[]{entity.isOnFire() ? 15 : entity.level().getBrightness(LightLayer.BLOCK, eyes), entity.level().getBrightness(LightLayer.SKY, eyes)};
    }

    private static void point(VertexConsumer output, Matrix4f pose, Vec3 rope, float sideX, float sideZ, float top, int piece, boolean back, int[] near, int[] far) {
        float along = (float) piece / PIECES;
        int light = LightTexture.pack((int) Mth.lerp(along, near[0], far[0]), (int) Mth.lerp(along, near[1], far[1]));
        float shade = piece % 2 == (back ? 1 : 0) ? 0.7F : 1;
        float x = (float) rope.x * along, z = (float) rope.z * along, hang = 1 - along;
        float y = (float) (rope.y > 0 ? rope.y * along * along : rope.y - rope.y * hang * hang);
        output.vertex(pose, x - sideX, y + top, z + sideZ).color(0.5F * shade, 0.4F * shade, 0.3F * shade, 1).uv2(light).endVertex();
        output.vertex(pose, x + sideX, y + WIDTH - top, z - sideZ).color(0.5F * shade, 0.4F * shade, 0.3F * shade, 1).uv2(light).endVertex();
    }
}
