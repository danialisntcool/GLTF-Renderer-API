package me.danialisntcool.gltfapi.client.platform;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.shaders.Uniform;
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
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

// Everything that differs between Minecraft versions. The forge project has a class with the same methods.
public final class Platform {
    public static final String SHADER_MOD = "iris";
    public static final String SHADER_MOD_NAME = "Iris";
    // Batching relies on details of Oculus. With Iris every model goes through the ordinary entity buffers.
    public static final boolean BATCHES_WITH_SHADER_PACKS = false;

    private static final Matrix3f VIEW = new Matrix3f();
    private static final Vector3f LIGHT = new Vector3f();
    private static Matrix3f inverseView;

    private Platform() {
    }

    public static boolean isModLoaded(String id) {
        return ModList.get().isLoaded(id);
    }

    public static float partialTick() {
        return Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
    }

    public static boolean showsDebugScreen() {
        return Minecraft.getInstance().getDebugOverlay().showDebugScreen();
    }

    public static KeyMapping inGameKey(String name, String category) {
        return new KeyMapping(name, KeyConflictContext.IN_GAME, InputConstants.UNKNOWN, category);
    }

    public static boolean isTranslucent(BlockState state, BakedModel model, RandomSource random) {
        return model.getRenderTypes(state, random, ModelData.EMPTY).contains(RenderType.translucent());
    }

    public static void multiply(PoseStack stack, Matrix4f matrix) {
        stack.mulPose(matrix);
    }

    // The -Z axis points at the viewer, as on 1.20.1. Vanilla turned this around in 1.21.
    public static Quaternionf cameraRotation(Camera camera) {
        return new Quaternionf(camera.rotation()).rotateY((float) Math.PI);
    }

    public static void pushModelView() {
        RenderSystem.getModelViewStack().pushMatrix();
    }

    public static void popModelView() {
        RenderSystem.getModelViewStack().popMatrix();
        RenderSystem.applyModelViewMatrix();
    }

    public static void resetModelView() {
        RenderSystem.getModelViewStack().identity();
        RenderSystem.applyModelViewMatrix();
    }

    // Turns view space back into world axes. Since 1.20.5 the model-view matrix holds the camera rotation.
    public static Matrix3f inverseView() {
        return inverseView != null ? inverseView : VIEW.set(RenderSystem.getModelViewMatrix()).transpose();
    }

    // For scenes with their own camera. Pass the result to restoreInverseView.
    public static Matrix3f replaceInverseView(Matrix3f value) {
        Matrix3f previous = inverseView;
        inverseView = value;
        return previous;
    }

    public static void restoreInverseView(Matrix3f previous) {
        inverseView = previous;
    }

    public static void levelLights(Matrix4f view, boolean nether) {
        RenderSystem.setShaderLights(view.transformDirection(new Vector3f(0.2F, 1, -0.7F).normalize()),
                view.transformDirection((nether ? new Vector3f(-0.2F, -1, 0.7F) : new Vector3f(-0.2F, 1, 0.7F)).normalize()));
    }

    // Vanilla lights are in the space of the pose. The mod's shaders light in view space.
    public static void prepareShader(ShaderInstance shader) {
        RenderSystem.setupShaderLights(shader);
        intoView(shader.LIGHT0_DIRECTION);
        intoView(shader.LIGHT1_DIRECTION);
        var view = shader.getUniform("IViewRotMat");
        if (view != null) view.set(inverseView());
    }

    private static void intoView(Uniform light) {
        if (light == null) return;
        var values = light.getFloatBuffer();
        light.set(RenderSystem.getModelViewMatrix().transformDirection(LIGHT.set(values.get(0), values.get(1), values.get(2))));
    }

    public static boolean showsLeash(Entity entity, Frustum frustum) {
        Entity holder = entity instanceof Leashable leashed ? leashed.getLeashHolder() : null;
        return holder != null && frustum.isVisible(holder.getBoundingBoxForCulling());
    }

    // After the level, vanilla has already removed the camera from the model-view matrix.
    public static void withCamera(Matrix4f view, Runnable draw) {
        pushModelView();
        RenderSystem.getModelViewStack().set(view);
        RenderSystem.applyModelViewMatrix();
        try {
            draw.run();
        } finally {
            popModelView();
        }
    }
}
