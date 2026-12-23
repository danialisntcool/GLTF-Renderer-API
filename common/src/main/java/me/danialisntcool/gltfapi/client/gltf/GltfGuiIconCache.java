package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.platform.Platform;
import me.danialisntcool.gltfapi.client.platform.Vertices;
import me.danialisntcool.gltfapi.client.platform.DrawType;
import me.danialisntcool.gltfapi.client.platform.ScratchBuffers;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import me.danialisntcool.gltfapi.api.client.GltfBounds;
import me.danialisntcool.gltfapi.api.client.GltfAppearance;
import me.danialisntcool.gltfapi.api.client.GltfNodeOverrides;
import me.danialisntcool.gltfapi.api.client.GltfApi;
import me.danialisntcool.gltfapi.api.client.GltfModelHandle;
import me.danialisntcool.gltfapi.api.client.GltfRenderContext;
import me.danialisntcool.gltfapi.api.client.GltfRenderMode;
import me.danialisntcool.gltfapi.generated.ModMetadata;
import net.minecraft.client.Minecraft;
import me.danialisntcool.gltfapi.client.render.GltfShaders;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;

import java.util.LinkedHashMap;
import java.util.Map;

public final class GltfGuiIconCache {
    private static final Map<Key, TextureTarget> CACHE = new LinkedHashMap<>(16, 0.75F, true);
    private static final ScratchBuffers BUFFERS = new ScratchBuffers(4096);
    private static final Map<TextureTarget, RenderType> DRAW_TYPES = new java.util.IdentityHashMap<>();
    private static final java.util.List<TextureTarget> RETIRED = new java.util.ArrayList<>();
    private static final java.util.List<TextureTarget> FREE = new java.util.ArrayList<>();
    private static final int MAX_FREE = 96, IDLE_FRAMES = 200;
    private static int idleFrames;
    private static long bytes;

    static long storageBytes() {
        return bytes;
    }


    private GltfGuiIconCache() {
    }

    static boolean isIconCapture(MultiBufferSource buffers) {
        return buffers == BUFFERS;
    }

    public static void beginFrame() {
        if (!RETIRED.isEmpty() || !FREE.isEmpty() && idleFrames++ > IDLE_FRAMES) try (CaptureState ignored = new CaptureState(true)) {
            if (RETIRED.isEmpty()) {
                for (TextureTarget target : FREE) target.destroyBuffers();
                FREE.clear();
            }
            for (TextureTarget target : RETIRED) {
                if (FREE.size() < MAX_FREE) FREE.add(target); else target.destroyBuffers();
            }
            if (!RETIRED.isEmpty()) idleFrames = 0;
            RETIRED.clear();
        }
    }

    private static TextureTarget acquire(int width, int height) {
        for (int index = FREE.size() - 1; index >= 0; index--) {
            if (FREE.get(index).width == width && FREE.get(index).height == height) return FREE.remove(index);
        }
        return new TextureTarget(width, height, true, Minecraft.ON_OSX);
    }

    private static int resolution(float pixels) {
        return Math.min(ModMetadata.ICON_MAX_RESOLUTION, Math.max(16, (int) Math.ceil(pixels) + 15 & ~15));
    }

    public static boolean render(GltfModelHandle handle, GltfRenderContext context) {
        long start = GltfRenderMetrics.beginSubmission();
        try {
            return renderIcon(handle, context);
        } finally {
            GltfRenderMetrics.endSubmission(start);
        }
    }

    private static boolean renderIcon(GltfModelHandle handle, GltfRenderContext context) {
        RenderSystem.assertOnRenderThread();
        GltfModel model = GltfModelManager.getInstance().findModel(handle.location());
        float[] color = RenderSystem.getShaderColor();
        if (model == null || !GltfRenderer.drawsGui()
                || color[0] != 1 || color[1] != 1 || color[2] != 1 || color[3] != 1
                || GltfRenderer.isRenderingShadowPass()
                || me.danialisntcool.gltfapi.api.client.GltfMaterialRenderers.find(handle.location()) != null) return false;
        boolean cacheable = model.supportsIconCache(context.options())
                && me.danialisntcool.gltfapi.client.GltfClientConfig.ICON_CACHE.get();
        Matrix4f view = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(context.poseStack().last().pose());
        Matrix4f options = context.options().transformationMatrix();
        Matrix4f mvp = new Matrix4f(RenderSystem.getProjectionMatrix()).mul(view).mul(options);
        Rectangle rectangle = project(model.renderBounds(context.options()), mvp);
        if (rectangle == null) return false;
        int screenWidth = Minecraft.getInstance().getWindow().getWidth();
        int screenHeight = Minecraft.getInstance().getWindow().getHeight();
        rectangle = rectangle.padded(2.0F / screenWidth, 2.0F / screenHeight);
        int width = resolution((rectangle.right - rectangle.left) * screenWidth * 0.5F);
        int height = resolution((rectangle.top - rectangle.bottom) * screenHeight * 0.5F);
        Key key = cacheable ? key(handle, context, view, options, width, height) : null;
        TextureTarget target = key == null ? null : CACHE.get(key);
        if (target == null) {
            cacheable &= ModMetadata.ICON_CACHE_ENTRIES > 0
                    && (long) width * height * 8 <= ModMetadata.ICON_CACHE_BYTES;
            target = capture(handle, context, rectangle, width, height);
            if (cacheable) {
                CACHE.put(key, target);
                bytes += (long) width * height * 8;
                trim();
            } else RETIRED.add(target);
            GltfRenderMetrics.icon(false);
        } else {
            GltfRenderMetrics.icon(true);
        }
        try {
            draw(target, rectangle, context.buffers());
        } finally {
            if (!cacheable) DRAW_TYPES.remove(target);
        }
        return true;
    }

    private static Key key(GltfModelHandle handle, GltfRenderContext context,
                           Matrix4f view, Matrix4f options, int width, int height) {
        Matrix4f linear = new Matrix4f(view).m30(0).m31(0).m32(0);
        var shader = GltfShaders.bufferedModelShader();
        RenderSystem.setupShaderLights(shader);
        var light0 = shader.LIGHT0_DIRECTION.getFloatBuffer();
        var light1 = shader.LIGHT1_DIRECTION.getFloatBuffer();
        return new Key(handle.location(), linear, options, context.options().scene(),
                context.options().nodes(), context.options().appearance(),
                context.packedLight(), context.packedOverlay(), context.renderMode(), width, height,
                GltfRenderer.usesBufferedPbr(context.renderMode()),
                new Vector3f(light0.get(0), light0.get(1), light0.get(2)),
                new Vector3f(light1.get(0), light1.get(1), light1.get(2)));
    }

    static Rectangle project(GltfBounds bounds, Matrix4f mvp) {
        Vector3f min = bounds.minimum();
        Vector3f max = bounds.maximum();
        Vector3f projectedMin = new Vector3f(Float.POSITIVE_INFINITY);
        Vector3f projectedMax = new Vector3f(Float.NEGATIVE_INFINITY);
        Vector3f corner = new Vector3f();
        for (int bits = 0; bits < 8; bits++) {
            corner.set((bits & 1) == 0 ? min.x : max.x, (bits & 2) == 0 ? min.y : max.y,
                    (bits & 4) == 0 ? min.z : max.z);
            mvp.transformProject(corner);
            projectedMin.min(corner);
            projectedMax.max(corner);
        }
        if (!projectedMin.isFinite() || !projectedMax.isFinite()
                || projectedMax.x - projectedMin.x < 0.000001F || projectedMax.y - projectedMin.y < 0.000001F
                || projectedMin.z < -1 || projectedMax.z > 1) return null;
        return new Rectangle(projectedMin.x, projectedMax.x, projectedMin.y, projectedMax.y, projectedMin.z);
    }

    private static TextureTarget capture(GltfModelHandle handle, GltfRenderContext context,
                                         Rectangle rectangle, int width, int height) {
        try (CaptureState ignored = new CaptureState(true)) {
            TextureTarget target = acquire(width, height);
            try {
                target.setClearColor(0, 0, 0, 0);
                RenderSystem.depthMask(true);
                RenderSystem.depthFunc(GL11.GL_LEQUAL);
                RenderSystem.enableDepthTest();
                target.clear(Minecraft.ON_OSX);
                target.bindWrite(true);
                Matrix4f crop = new Matrix4f().translation(
                        -(rectangle.left + rectangle.right) / (rectangle.right - rectangle.left),
                        -(rectangle.bottom + rectangle.top) / (rectangle.top - rectangle.bottom), 0)
                        .scale(2 / (rectangle.right - rectangle.left), 2 / (rectangle.top - rectangle.bottom), 1);
                RenderSystem.setProjectionMatrix(crop.mul(RenderSystem.getProjectionMatrix()), VertexSorting.ORTHOGRAPHIC_Z);
                GltfApi.renderBuffered(handle, new GltfRenderContext(context.poseStack(), BUFFERS,
                        context.packedLight(), context.packedOverlay(), context.options()).withRenderMode(context.renderMode()));
                BUFFERS.endBatch();
                target.setFilterMode(GL11.GL_LINEAR);
                return target;
            } catch (RuntimeException | LinkageError exception) {
                BUFFERS.abort();
                target.destroyBuffers();
                throw exception;
            }
        }
    }

    private static void draw(TextureTarget target, Rectangle rectangle, MultiBufferSource buffers) {
        Matrix4f inverse = new Matrix4f(RenderSystem.getProjectionMatrix())
                .mul(RenderSystem.getModelViewMatrix()).invert();
        VertexConsumer builder = buffers.getBuffer(DRAW_TYPES.computeIfAbsent(target, GltfGuiIconCache::drawType));
        emit(builder, inverse, rectangle.left, rectangle.bottom, rectangle.depth, 0, 0);
        emit(builder, inverse, rectangle.right, rectangle.bottom, rectangle.depth, 1, 0);
        emit(builder, inverse, rectangle.right, rectangle.top, rectangle.depth, 1, 1);
        emit(builder, inverse, rectangle.left, rectangle.top, rectangle.depth, 0, 1);
    }

    static Vector3f unproject(Matrix4f inverse, float x, float y, float z) {
        return inverse.transformProject(new Vector3f(x, y, z));
    }

    private static void emit(VertexConsumer builder, Matrix4f inverse, float x, float y, float z, float u, float v) {
        Vector3f position = unproject(inverse, x, y, z);
        Vertices.textured(builder, position.x, position.y, position.z, u, v);
    }

    private static RenderType drawType(TextureTarget target) {
        java.util.ArrayDeque<GltfNativeState> states = new java.util.ArrayDeque<>();
        return new DrawType("gltf_gui_icon", DefaultVertexFormat.POSITION_TEX, VertexFormat.Mode.QUADS,
                256, false, () -> {
            states.push(new GltfNativeState(1));
            RenderSystem.setShader(GltfShaders::iconShader);
            RenderSystem.setShaderTexture(0, target.getColorTextureId());
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            GltfTransmission.claimBlendState();
            RenderSystem.enableBlend();
            RenderSystem.blendFuncSeparate(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA,
                    GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        }, () -> states.pop().close()) {
            @Override
            protected void submit(Runnable draw) {
                setupRenderState();
                try {
                    draw.run();
                    GltfRenderMetrics.draw(1);
                } finally {
                    clearRenderState();
                }
            }
        };
    }

    static void invalidate(ResourceLocation texture) {
        var iterator = CACHE.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            GltfModel model = GltfModelManager.getInstance().findModel(entry.getKey().model());
            if (model != null && !model.usesTexture(texture)) continue;
            TextureTarget target = entry.getValue();
            bytes -= (long) target.width * target.height * 8;
            DRAW_TYPES.remove(target);
            RETIRED.add(target);
            iterator.remove();
        }
    }

    private static void trim() {
        while (CACHE.size() > ModMetadata.ICON_CACHE_ENTRIES || bytes > ModMetadata.ICON_CACHE_BYTES) {
            var iterator = CACHE.entrySet().iterator();
            TextureTarget target = iterator.next().getValue();
            iterator.remove();
            bytes -= (long) target.width * target.height * 8;
            DRAW_TYPES.remove(target);
            RETIRED.add(target);
        }
    }

    public static void clear() {
        if (!CACHE.isEmpty() || !RETIRED.isEmpty() || !FREE.isEmpty()) try (CaptureState ignored = new CaptureState(true)) {
            for (TextureTarget target : FREE) target.destroyBuffers();
            FREE.clear();
            for (TextureTarget target : CACHE.values()) target.destroyBuffers();
            CACHE.clear();
            DRAW_TYPES.clear();
            for (TextureTarget target : RETIRED) target.destroyBuffers();
            RETIRED.clear();
        }
        DRAW_TYPES.clear();
        bytes = 0;
    }

    record Rectangle(float left, float right, float bottom, float top, float depth) {
        Rectangle padded(float x, float y) {
            return new Rectangle(left - x, right + x, bottom - y, top + y, depth);
        }
    }

    private record Key(ResourceLocation model, Matrix4f pose, Matrix4f options, String scene,
                       GltfNodeOverrides nodes, GltfAppearance appearance,
                       int light, int overlay, GltfRenderMode mode, int width, int height, boolean pbr,
                       Vector3f light0, Vector3f light1) {
    }

    private static final class CaptureState implements AutoCloseable {
        private final GltfNativeState nativeState;
        private final Matrix4f projection = new Matrix4f(RenderSystem.getProjectionMatrix());
        private final VertexSorting sorting = RenderSystem.getVertexSorting();
        private final int drawTarget;
        private final int readTarget;
        private final int[] viewport = new int[4];
        private final boolean scissor;
        private final float[] clearColor = new float[4];
        private final double clearDepth;
        private final boolean capture;

        private CaptureState(boolean capture) {
            this.capture = capture;
            nativeState = new GltfNativeState(capture ? 9 : 1);
            drawTarget = capture ? GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) : 0;
            readTarget = capture ? GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING) : 0;
            scissor = capture && GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
            clearDepth = capture ? GL11.glGetDouble(GL11.GL_DEPTH_CLEAR_VALUE) : 1;
            if (capture) try (MemoryStack stack = MemoryStack.stackPush()) {
                var values = stack.mallocInt(4);
                GL11.glGetIntegerv(GL11.GL_VIEWPORT, values);
                values.get(viewport);
                var colors = stack.mallocFloat(4);
                GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, colors);
                colors.get(clearColor);
            }
            Platform.pushModelView();
            if (capture) RenderSystem.disableScissor();
        }

        @Override
        public void close() {
            Platform.popModelView();
            RenderSystem.setProjectionMatrix(projection, sorting);
            if (capture) {
                Minecraft minecraft = Minecraft.getInstance();
                if (minecraft != null && minecraft.getMainRenderTarget().frameBufferId == drawTarget)
                    minecraft.getMainRenderTarget().bindWrite(false);
                else GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawTarget);
                GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readTarget);
                GlStateManager._viewport(viewport[0], viewport[1], viewport[2], viewport[3]);
                if (scissor) GlStateManager._enableScissorTest(); else GlStateManager._disableScissorTest();
                GlStateManager._clearColor(clearColor[0], clearColor[1], clearColor[2], clearColor[3]);
                GlStateManager._clearDepth(clearDepth);
            }
            nativeState.close();
        }
    }
}
