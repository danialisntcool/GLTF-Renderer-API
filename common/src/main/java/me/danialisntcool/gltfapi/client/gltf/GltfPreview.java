package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.platform.Platform;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

public final class GltfPreview {
    private static final float FIELD_OF_VIEW = (float) Math.toRadians(40);
    private final Vector3f center = new Vector3f();
    private float radius = 1;
    private float yaw, pitch, distance, panX, panY;

    public boolean wireframe, skeleton, restBounds, posedBounds;
    public GltfChannel channel = GltfChannel.FINAL;
    public GltfMaterial material;
    public int selectedNode = -1;

    public GltfPreview() {
        resetView();
    }

    public void frame(GltfModel model) {
        var statistics = model.statistics();
        Vector3f minimum = statistics.minimum(), maximum = statistics.maximum();
        center.set(minimum).add(maximum).mul(0.5F);
        radius = Math.max(1e-4F, minimum.distance(maximum) / 2);
        resetView();
    }

    public void resetView() {
        yaw = (float) Math.toRadians(-30);
        pitch = (float) Math.toRadians(18);
        distance = 1.15F / (float) Math.sin(FIELD_OF_VIEW / 2);
        panX = panY = 0;
    }

    public void orbit(double x, double y) {
        yaw += (float) x;
        pitch = Math.max(-1.55F, Math.min(1.55F, pitch + (float) y));
    }

    public void pan(double x, double y) {
        panX += (float) x * distance;
        panY += (float) y * distance;
    }

    public void zoom(double steps) {
        distance = Math.max(0.05F, Math.min(40, distance * (float) Math.pow(0.88, steps)));
    }

    // Coordinates are in GUI pixels.
    public void draw(GuiGraphics graphics, int x, int y, int width, int height, GltfModel model, GltfRenderOptions options) {
        if (width <= 0 || height <= 0) return;
        graphics.flush();
        var window = Minecraft.getInstance().getWindow();
        double scale = window.getGuiScale();
        draw(graphics.bufferSource(), (int) (x * scale), window.getHeight() - (int) ((y + height) * scale),
                (int) (width * scale), (int) (height * scale), model, options);
    }

    void draw(net.minecraft.client.renderer.MultiBufferSource.BufferSource buffers, int left, int bottom, int width, int height,
              GltfModel model, GltfRenderOptions options) {
        int viewportX = GlStateManager.Viewport.x(), viewportY = GlStateManager.Viewport.y();
        int viewportWidth = GlStateManager.Viewport.width(), viewportHeight = GlStateManager.Viewport.height();
        Matrix4f projection = RenderSystem.getProjectionMatrix();
        VertexSorting sorting = RenderSystem.getVertexSorting();
        float fogStart = RenderSystem.getShaderFogStart(), fogEnd = RenderSystem.getShaderFogEnd();
        Matrix4f view = new Matrix4f().translation(panX, panY, -distance).rotateX(pitch).rotateY(yaw);
        Matrix3f inverseView = Platform.replaceInverseView(new Matrix3f(view).invert());
        Platform.pushModelView();
        RenderSystem.enableScissor(left, bottom, Math.max(1, width), Math.max(1, height));
        try {
            RenderSystem.depthMask(true);
            RenderSystem.clearDepth(1);
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            RenderSystem.viewport(left, bottom, Math.max(1, width), Math.max(1, height));
            Platform.resetModelView();
            float near = Math.max(0.005F, distance - 4), far = distance + 8;
            RenderSystem.setProjectionMatrix(new Matrix4f().perspective(FIELD_OF_VIEW, (float) width / Math.max(1, height), near, far),
                    VertexSorting.DISTANCE_TO_ORIGIN);
            RenderSystem.setShaderFogStart(Float.MAX_VALUE);
            RenderSystem.setShaderFogEnd(Float.MAX_VALUE);
            Platform.levelLights(new Matrix4f().set3x3(new Matrix3f(view)), false);
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            PoseStack pose = new PoseStack();
            Platform.multiply(pose, view);
            pose.last().normal().set(new Matrix3f(view));
            pose.scale(1 / radius, 1 / radius, 1 / radius);
            pose.translate(-center.x, -center.y, -center.z);
            draw(model, pose, buffers, options);
        } finally {
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            RenderSystem.disableScissor();
            RenderSystem.viewport(viewportX, viewportY, viewportWidth, viewportHeight);
            RenderSystem.setProjectionMatrix(projection, sorting);
            Platform.restoreInverseView(inverseView);
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
            Lighting.setupFor3DItems();
            Platform.popModelView();
        }
    }

    private void draw(GltfModel model, PoseStack pose, net.minecraft.client.renderer.MultiBufferSource.BufferSource buffers,
                      GltfRenderOptions options) {
        Matrix4f modelView = pose.last().pose();
        if (channel == GltfChannel.FINAL || !GltfDebugDraw.mesh(model, options, modelView, channel, material, 0xFF6B7178, false)) {
            GltfRenderer.renderDirect(model, pose, buffers, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, options);
            buffers.endBatch();
        }
        if (wireframe) GltfDebugDraw.mesh(model, options, modelView, null, null, 0xFF10131A, true);
        if (restBounds || posedBounds) {
            try (var lines = new GltfDebugDraw.Lines(true)) {
                var statistics = model.statistics();
                Vector3f low = statistics.minimum(), high = statistics.maximum();
                if (restBounds) lines.box(modelView, new float[]{low.x, low.y, low.z, high.x, high.y, high.z}, 0xFFE6B450);
                if (posedBounds) lines.box(modelView, model.renderState(options).box(model), 0xFF7BC47F);
            }
        }
        if (skeleton || selectedNode >= 0) {
            try (var lines = new GltfDebugDraw.Lines(false)) {
                GltfRenderState state = model.renderState(options);
                if (skeleton) lines.skeleton(model, state, modelView, radius * 0.024F, selectedNode);
                else lines.axes(modelView, state.transforms()[selectedNode], radius * 0.12F);
            }
        }
    }
}