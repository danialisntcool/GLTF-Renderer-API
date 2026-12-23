package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.shaders.BlendMode;
import com.mojang.blaze3d.systems.RenderSystem;
import me.danialisntcool.gltfapi.api.client.GltfBounds;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

final class GltfTransmission {
    private static final int SCENE = 1;
    private static final int BLENDED = 2;
    private static final BlendMode NO_BLEND_BLOCK = new BlendMode();
    private static final GltfTransmission BEHIND = new GltfTransmission();
    private static final GltfTransmission FRONT = new GltfTransmission();
    private static final GltfTransmission IMMEDIATE = new GltfTransmission();
    private static boolean window;
    private static int windowTarget;
    private static GltfSceneColor.Region activeRegion;

    private final GltfNativeBatch batch = new GltfNativeBatch(this::capture);
    private final Matrix4f combined = new Matrix4f();
    private final Vector4f corner = new Vector4f();
    private float left, bottom, right, top;
    private float roughness;
    private boolean unbounded;

    private GltfTransmission() {
        reset();
    }

    static boolean usesScene() {
        return GltfSceneColor.available() && !GltfShaderPackCompat.isShaderPackInUse()
                && !GltfShaderPackCompat.isRenderingShadowPass()
                && !GltfRenderer.drawsGui();
    }

    static boolean deferrable(GltfModel model, GltfPrimitive primitive) {
        return primitive.material().transmissive() && primitive.material().alphaMode() != GltfMaterial.AlphaMode.BLEND
                && !model.requiresCpuDeformation();
    }

    static void beginWorld(int target) {
        BEHIND.discard();
        FRONT.discard();
        window = true;
        windowTarget = target;
    }

    static boolean waiting() {
        return !FRONT.batch.isEmpty();
    }

    static void flushBehind() {
        BEHIND.flushWindow();
    }

    static void endWorld() {
        if (!window) return;
        window = false;
        BEHIND.flushWindow();
        FRONT.flushWindow();
    }

    private void flushWindow() {
        if (batch.isEmpty()) return;
        int target = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        try {
            if (target != windowTarget) GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, windowTarget);
            GltfSceneColor.invalidate();
            flush();
        } finally {
            if (target != windowTarget) GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target);
        }
    }

    static void cancelWorld() {
        window = false;
        BEHIND.discard();
        FRONT.discard();
    }

    private static boolean deferring() {
        float[] color = RenderSystem.getShaderColor();
        return window && color[0] == 1 && color[1] == 1 && color[2] == 1 && color[3] == 1
                && GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) == windowTarget;
    }

    static void add(GltfModel model, GltfRenderState state, GltfPrimitive primitive, Matrix4f view, Matrix4f pose, int light, int overlay,
                    boolean mirrored, float dissolve) {
        GltfTransmission queue = !deferring() ? IMMEDIATE
                : GltfWorldQueue.beforeTerrain() && GltfWorldQueue.hiddenByTerrain(model, state, view) ? BEHIND : FRONT;
        queue.include(state, primitive, pose);
        queue.batch.add(model, state, primitive, pose, light, overlay, mirrored, dissolve);
    }

    static boolean hasImmediate() {
        return !IMMEDIATE.batch.isEmpty();
    }

    static void flushImmediate() {
        IMMEDIATE.flush();
    }

    private void flush() {
        try {
            batch.flush();
        } finally {
            activeRegion = null;
            reset();
        }
    }

    private void discard() {
        batch.close();
        reset();
    }

    private void reset() {
        left = bottom = Float.POSITIVE_INFINITY;
        right = top = Float.NEGATIVE_INFINITY;
        roughness = 0;
        unbounded = false;
    }

    private void include(GltfRenderState state, GltfPrimitive primitive, Matrix4f pose) {
        roughness = Math.max(roughness, blur(primitive.material()));
        if (unbounded) return;
        if (primitive.skinIndex() >= 0) {
            unbounded = true;
            return;
        }
        GltfBounds bounds = primitive.morphedBounds(state.morphWeights()[primitive.nodeIndex()]);
        Vector3f min = bounds.minimum(), max = bounds.maximum();
        float margin = primitive.material().extensions().volume().thickness();
        combined.set(RenderSystem.getProjectionMatrix()).mul(pose);
        for (int bits = 0; bits < 8; bits++) {
            combined.transform(corner.set((bits & 1) == 0 ? min.x - margin : max.x + margin,
                    (bits & 2) == 0 ? min.y - margin : max.y + margin,
                    (bits & 4) == 0 ? min.z - margin : max.z + margin, 1));
            if (!(corner.w > 0.01F)) {
                unbounded = true;
                return;
            }
            left = Math.min(left, corner.x / corner.w);
            right = Math.max(right, corner.x / corner.w);
            bottom = Math.min(bottom, corner.y / corner.w);
            top = Math.max(top, corner.y / corner.w);
        }
    }

    private void capture() {
        int[] viewport = GltfSceneColor.readViewport();
        float lod = lod(roughness, viewport[2]);
        GltfSceneColor.Region region = GltfSceneColor.fullRegion();
        if (!unbounded) {
            int blur = 4 << GltfSceneColor.levels(lod) - 1;
            region = new GltfSceneColor.Region(
                    pixel(left, viewport[2], -blur), pixel(bottom, viewport[3], -blur),
                    pixel(right, viewport[2], blur + 1), pixel(top, viewport[3], blur + 1));
        }
        // An empty region means every surface is off screen, so a one-pixel copy keeps the draw valid.
        if (region.isEmpty()) region = new GltfSceneColor.Region(0, 0, 1, 1);
        GltfSceneColor.refresh();
        GltfSceneColor.capture(region, lod);
        activeRegion = region;
    }

    // An index near one barely scatters, however rough the surface is.
    private static float blur(GltfMaterial material) {
        return material.roughnessFactor() * Math.max(0, Math.min(1, material.extensions().ior() * 2 - 2));
    }

    static float lod(float roughness, int width) {
        return roughness <= 0 ? 0 : (float) (Math.log(Math.max(1, width)) / Math.log(2)) * roughness;
    }

    private static int pixel(float ndc, int size, int margin) {
        return Math.max(0, Math.min(size, (int) Math.floor((ndc * 0.5F + 0.5F) * size) + margin));
    }

    static int prepare(GltfExtendedShader shader, GltfMaterial material) {
        int mode = !material.transmissive() ? 0 : usesScene() ? SCENE : BLENDED;
        if (mode == SCENE) {
            int[] viewport = GltfSceneColor.readViewport();
            var region = activeRegion != null ? activeRegion : GltfSceneColor.fullRegion();
            if (GltfSceneColor.capture(region, lod(blur(material), viewport[2]))) {
                applyScene(shader, GltfSceneColor.captured());
            } else {
                mode = BLENDED;
            }
        }
        shader.getUniform("TransmissionMode").set(mode);
        shader.select(material, mode == SCENE ? GltfSceneColor.texture() : 0);
        return mode;
    }

    private static void applyScene(GltfExtendedShader shader, GltfSceneColor.Region region) {
        int[] viewport = GltfSceneColor.viewport();
        float width = viewport[2], height = viewport[3];
        shader.getUniform("SceneViewport").set(viewport[0], viewport[1], width, height);
        shader.getUniform("SceneRegion").set((region.left() + 0.5F) / width, (region.bottom() + 0.5F) / height,
                (region.right() - 0.5F) / width, (region.top() - 0.5F) / height);
        shader.getUniform("SceneMaxLod").set((float) GltfSceneColor.maxLod());
    }

    // A shader without a blend block switches blending off when it follows a vanilla shader. Do that before setting ours.
    static void claimBlendState() {
        NO_BLEND_BLOCK.apply();
    }

    static void blendState(GltfMaterial material, int mode) {
        claimBlendState();
        RenderSystem.depthMask(true);
        if (mode == BLENDED) {
            RenderSystem.enableBlend();
            RenderSystem.blendFuncSeparate(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        } else if (material.alphaMode() == GltfMaterial.AlphaMode.BLEND) {
            RenderSystem.enableBlend();
            if (GltfRenderer.drawsGui()) {
                RenderSystem.blendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
            } else {
                RenderSystem.defaultBlendFunc();
            }
        } else {
            RenderSystem.disableBlend();
        }
    }

    static void clear() {
        cancelWorld();
        IMMEDIATE.discard();
        activeRegion = null;
        GltfSceneColor.clear();
    }
}
