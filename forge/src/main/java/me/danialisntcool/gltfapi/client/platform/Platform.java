package me.danialisntcool.gltfapi.client.platform;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.fml.ModList;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

// Everything that differs between Minecraft versions. The neoforge project has a class with the same methods.
public final class Platform {
    public static final String SHADER_MOD = "oculus";
    public static final String SHADER_MOD_NAME = "Oculus";
    public static final boolean BATCHES_WITH_SHADER_PACKS = true;

    private Platform() {
    }

    public static boolean isModLoaded(String id) {
        return ModList.get().isLoaded(id);
    }

    public static float partialTick() {
        return Minecraft.getInstance().getFrameTime();
    }

    public static boolean showsDebugScreen() {
        return Minecraft.getInstance().options.renderDebug;
    }

    public static KeyMapping inGameKey(String name, String category) {
        return new KeyMapping(name, KeyConflictContext.IN_GAME, InputConstants.UNKNOWN, category);
    }

    public static boolean isTranslucent(BlockState state, BakedModel model, RandomSource random) {
        return model.getRenderTypes(state, random, ModelData.EMPTY).contains(RenderType.translucent());
    }

    public static void multiply(PoseStack stack, Matrix4f matrix) {
        stack.mulPoseMatrix(matrix);
    }

    // The -Z axis points at the viewer.
    public static Quaternionf cameraRotation(Camera camera) {
        return camera.rotation();
    }

    public static void pushModelView() {
        RenderSystem.getModelViewStack().pushPose();
    }

    public static void popModelView() {
        RenderSystem.getModelViewStack().popPose();
        RenderSystem.applyModelViewMatrix();
    }

    public static void resetModelView() {
        RenderSystem.getModelViewStack().setIdentity();
        RenderSystem.applyModelViewMatrix();
    }

    // Turns view space back into world axes.
    public static Matrix3f inverseView() {
        return RenderSystem.getInverseViewRotationMatrix();
    }

    // For scenes with their own camera. Pass the result to restoreInverseView.
    public static Matrix3f replaceInverseView(Matrix3f value) {
        Matrix3f previous = new Matrix3f(RenderSystem.getInverseViewRotationMatrix());
        RenderSystem.setInverseViewRotationMatrix(value);
        return previous;
    }

    public static void restoreInverseView(Matrix3f previous) {
        RenderSystem.setInverseViewRotationMatrix(previous);
    }

    public static void levelLights(Matrix4f view, boolean nether) {
        if (nether) Lighting.setupNetherLevel(view);
        else Lighting.setupLevel(view);
    }

    // The mod's shaders light in view space, which is what this version already provides.
    public static void prepareShader(ShaderInstance shader) {
    }

    // This version draws leashes in MobRenderer only.
    public static boolean showsLeash(Entity entity, Frustum frustum) {
        return false;
    }

    // This version keeps the camera outside the model-view matrix, so nothing has to be put back.
    public static void withCamera(Matrix4f view, Runnable draw) {
        draw.run();
    }
}
