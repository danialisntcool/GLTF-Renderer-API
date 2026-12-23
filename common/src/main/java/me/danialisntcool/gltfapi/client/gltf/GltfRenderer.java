package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.platform.Platform;
import me.danialisntcool.gltfapi.client.platform.Vertices;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import me.danialisntcool.gltfapi.client.render.GltfShaders;
import me.danialisntcool.gltfapi.client.render.GltfRenderTypes;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import me.danialisntcool.gltfapi.api.client.GltfRenderMode;
import me.danialisntcool.gltfapi.api.client.GltfMaterialRenderers;
import me.danialisntcool.gltfapi.api.client.GltfMaterialRenderer;
import me.danialisntcool.gltfapi.api.client.GltfMaterialRenderContext;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import me.danialisntcool.gltfapi.generated.ModMetadata;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public final class GltfRenderer {
    private static final Vector3f SORT_CENTER = new Vector3f();
    private static final Matrix4f SORT_VIEW = new Matrix4f();
    private static final Matrix3f NATIVE_NORMAL = new Matrix3f();
    private static final Matrix4f OUTLINE_ROOT = new Matrix4f();
    private static final Matrix4f OUTLINE_POSE = new Matrix4f();
    static final ResourceLocation WHITE_TEXTURE = ResourceLocation.fromNamespaceAndPath("gltf_renderer_api", "textures/white.png");
    private static final Map<ShaderInstance, MaterialState> MATERIAL_STATES = new java.util.IdentityHashMap<>();

    private GltfRenderer() {
    }

    // Written inside GltfApi, this conversion would keep that class from loading on a server, where addons may create handles.
    public static MultiBufferSource worldBuffers() {
        return net.minecraft.client.Minecraft.getInstance().renderBuffers().bufferSource();
    }

    public static void render(GltfModel model, PoseStack poseStack, MultiBufferSource buffers,
                              int packedLight, int packedOverlay, GltfRenderOptions options) {
        render(model, poseStack, buffers, packedLight, packedOverlay, options, GltfRenderMode.AUTO);
    }

    public static void render(GltfModel model, PoseStack poseStack, MultiBufferSource buffers,
                              int packedLight, int packedOverlay, GltfRenderOptions options, GltfRenderMode mode) {
        draw(model, poseStack, buffers, packedLight, packedOverlay, options, mode);
    }

    // False when the model is outside the view.
    public static boolean draw(GltfModel model, PoseStack poseStack, MultiBufferSource buffers,
                               int packedLight, int packedOverlay, GltfRenderOptions options, GltfRenderMode mode) {
        RenderSystem.assertOnRenderThread();
        return model.requiresCpuDeformation() || usesCompatibilityPath(mode) && !dissolvesNatively(options, mode)
                ? drawBuffered(model, poseStack, buffers, packedLight, packedOverlay, options, mode)
                : renderDirect(model, poseStack, buffers, packedLight, packedOverlay, options);
    }

    // Uses this mod's shaders even while a shader pack is active.
    static boolean renderDirect(GltfModel model, PoseStack poseStack, MultiBufferSource buffers,
                                int packedLight, int packedOverlay, GltfRenderOptions options) {
        if (model.requiresCpuDeformation()) {
            return renderPass(model, poseStack, buffers, packedLight, packedOverlay, options, Pass.BUFFERED_PBR);
        }
        try (GltfNativeState ignored = GltfNativeState.forModels()) {
            GltfNativeState.useWorldLight();
            return renderPass(model, poseStack, buffers, packedLight, packedOverlay, options, Pass.NATIVE);
        }
    }

    public static void render(GltfModel model, PoseStack poseStack, MultiBufferSource buffers,
                              int packedLight, int packedOverlay) {
        render(model, poseStack, buffers, packedLight, packedOverlay, GltfRenderOptions.DEFAULT);
    }

    public static void renderBuffered(GltfModel model, PoseStack poseStack, MultiBufferSource buffers,
                                      int packedLight, int packedOverlay, GltfRenderOptions options) {
        renderBuffered(model, poseStack, buffers, packedLight, packedOverlay, options, GltfRenderMode.AUTO);
    }

    public static void renderBuffered(GltfModel model, PoseStack poseStack, MultiBufferSource buffers,
                                      int packedLight, int packedOverlay, GltfRenderOptions options,
                                      GltfRenderMode mode) {
        drawBuffered(model, poseStack, buffers, packedLight, packedOverlay, options, mode);
    }

    public static boolean drawBuffered(GltfModel model, PoseStack poseStack, MultiBufferSource buffers,
                                       int packedLight, int packedOverlay, GltfRenderOptions options,
                                       GltfRenderMode mode) {
        RenderSystem.assertOnRenderThread();
        Pass pass = GltfShaderPackCompat.isRenderingShadowPass() ? Pass.SHADOW
                : usesBufferedPbr(mode) ? Pass.BUFFERED_PBR : Pass.COMPATIBLE;
        if (!drawsUndithered(options)) return true;
        if (Platform.BATCHES_WITH_SHADER_PACKS && pass == Pass.SHADOW && GltfClientConfig.SHADER_GEOMETRY_CACHE.get()
                && GltfMaterialRenderers.find(model.location()) == null && GltfShaderPackCompat.isWorldSource(buffers)) {
            var state = GltfShaderPackCompat.worldState(buffers);
            if (state != null) {
                try (var ignored = new GltfNativeState();
                     var phase = GltfShaderPackCompat.enterPhase(state);
                     var batch = new GltfCompatibleBatch(true)) {
                    batch.add(model, poseStack.last().pose(), poseStack.last().normal(), buffers,
                            packedLight, packedOverlay, options, mode);
                    batch.flush();
                }
                return true;
            }
        }
        return renderPass(model, poseStack, buffers, packedLight, packedOverlay, options, pass);
    }

    // Entity shaders cannot dither, so they draw only the dominant half of a transition.
    static boolean drawsUndithered(GltfRenderOptions options) {
        float dissolve = options.dissolve();
        return dissolve == 0 || (dissolve > 0 ? dissolve >= 0.5F : dissolve > -0.5F);
    }

    public static boolean dissolvesNatively(GltfRenderOptions options, GltfRenderMode mode) {
        return options.dissolve() != 0 && usesBufferedPbr(mode) && !drawsGui();
    }

    private enum Pass { NATIVE, BUFFERED_PBR, COMPATIBLE, SHADOW }

    private static final Comparator<RenderCall> BACK_TO_FRONT =
            Comparator.comparingDouble(RenderCall::distanceSquared).reversed();

    private static boolean renderPass(GltfModel model, PoseStack poseStack, MultiBufferSource buffers,
                                   int packedLight, int packedOverlay, GltfRenderOptions options,
                                   Pass pass) {
        GltfRenderState state = model.renderState(options);
        boolean scene = (pass == Pass.NATIVE || pass == Pass.BUFFERED_PBR) && model.hasTransmission(options)
                && GltfTransmission.usesScene();
        boolean custom = GltfMaterialRenderers.find(model.location()) != null;
        boolean defers = scene && !custom;
        GltfNodeCuller culler = pass == Pass.SHADOW ? null : new GltfNodeCuller();
        Matrix4f view = culler == null ? poseStack.last().pose() : culler.modelView(poseStack.last().pose());
        var coverage = culler == null ? GltfNodeCuller.Coverage.INSIDE : culler.begin(model, state, view);
        if (coverage == GltfNodeCuller.Coverage.OUTSIDE) return false;
        if (GltfInspection.recording() && culler != null && !drawsGui()) {
            GltfInspection.record(model, options, view, decision(coverage));
        }
        List<RenderCall> transparent = null;
        Matrix4f transform = new Matrix4f();
        var streaming = pass == Pass.SHADOW ? null : GltfModelManager.getInstance().streaming();
        boolean gui = streaming != null && drawsGui();
        for (GltfPrimitive primitive : model.primitives(options)) {
            if (!state.visibleNodes().get(primitive.nodeIndex())) continue;
            if (streaming != null) streaming.request(model, state, primitive, view, gui);
            Matrix4f node = state.transforms()[primitive.nodeIndex()];
            boolean transmit = defers && GltfTransmission.deferrable(model, primitive);
            boolean blend = primitive.material().blends(defers);
            for (Matrix4f instance : primitive.instances()) {
                node.mul(instance, transform);
                if (coverage == GltfNodeCuller.Coverage.PARTIAL && !culler.visible(model, state, primitive, transform)) continue;
                if (transmit) {
                    GltfTransmission.add(model, state, primitive, view, new Matrix4f(view).mul(transform),
                            packedLight, packedOverlay, model.mirrored(primitive, state, transform), options.dissolve());
                } else if (blend) {
                    float distance = primitiveDistanceSquared(model, state, primitive, transform, view);
                    if ((pass == Pass.NATIVE || pass == Pass.BUFFERED_PBR) && GltfMaterialRenderers.find(model.location()) == null
                            && GltfBlendQueue.defer(model, state, primitive, view, transform, packedLight, packedOverlay,
                            options.dissolve(), distance)) continue;
                    if (transparent == null) transparent = new ArrayList<>();
                    transparent.add(new RenderCall(primitive, new Matrix4f(transform), distance));
                } else {
                    drawPrimitive(model, state, primitive, transform, poseStack, buffers,
                            packedLight, packedOverlay, pass, view, options.dissolve());
                }
            }
        }
        // Parts that wait in the caller's buffers have to be on screen before glass and the scene copy.
        boolean waiting = pass == Pass.NATIVE ? custom && transparent != null
                : pass == Pass.BUFFERED_PBR && scene && (transparent != null || GltfTransmission.hasImmediate());
        if (waiting && buffers instanceof MultiBufferSource.BufferSource source) source.endBatch();
        if (defers) GltfTransmission.flushImmediate();
        if (transparent == null) return true;
        if (scene) GltfSceneColor.refresh();
        transparent.sort(BACK_TO_FRONT);
        for (RenderCall call : transparent) {
            drawPrimitive(model, state, call.primitive(), call.transform(), poseStack, buffers,
                    packedLight, packedOverlay, pass, view, options.dissolve());
        }
        return true;
    }

    static GltfInspection.Decision decision(GltfNodeCuller.Coverage coverage) {
        return coverage == GltfNodeCuller.Coverage.PARTIAL ? GltfInspection.Decision.PARTIAL : GltfInspection.Decision.FULL;
    }

    private static void drawPrimitive(GltfModel model, GltfRenderState state, GltfPrimitive primitive,
                                      Matrix4f transform, PoseStack poseStack, MultiBufferSource buffers,
                                      int light, int overlay, Pass pass, Matrix4f view, float dissolve) {
        if (pass != Pass.NATIVE) {
            renderBufferedPrimitive(model, state, primitive, transform, poseStack, buffers, light, overlay,
                    pass == Pass.SHADOW, pass == Pass.BUFFERED_PBR);
        } else if (!renderCustom(model, state, primitive, transform, poseStack, buffers, light, overlay)) {
            if (GltfMaterialRenderers.find(model.location()) != null) {
                // The callback may have drawn with vanilla types, which take the light map away.
                GltfNativeState.useWorldLight();
                GltfModelShader.forgetTextures();
            }
            boolean mirrored = model.mirrored(primitive, state, transform);
            renderPrimitive(model, state, primitive, view.mul(transform, transform), mirrored, light, overlay, dissolve);
        }
    }

    public static void render(GltfModel model, PoseStack poseStack, MultiBufferSource buffers, int packedLight) {
        render(model, poseStack, buffers, packedLight, OverlayTexture.NO_OVERLAY);
    }

    public static boolean usesCompatibilityPath() {
        return usesCompatibilityPath(GltfRenderMode.AUTO);
    }

    public static boolean usesCompatibilityPath(GltfRenderMode requested) {
        if (GltfShaderPackCompat.isShaderPackInUse() || GltfShaderPackCompat.isRenderingShadowPass()) {
            return true;
        }
        GltfRenderMode mode = requested == GltfRenderMode.AUTO ? GltfClientConfig.RENDER_MODE.get() : requested;
        // Embeddium replaces terrain rendering only. Entities and items keep the vanilla GL state this path expects.
        return mode.usesBuffered(false, false);
    }

    public static boolean usesBufferedPbr(GltfRenderMode requested) {
        if (GltfShaderPackCompat.isRenderingShadowPass()
                || GltfShaderPackCompat.isShaderPackInUse() && !drawsGui()) {
            return false;
        }
        GltfRenderMode mode = requested == GltfRenderMode.AUTO ? GltfClientConfig.RENDER_MODE.get() : requested;
        return mode != GltfRenderMode.BUFFERED;
    }

    public static boolean isRenderingShadowPass() {
        return GltfShaderPackCompat.isRenderingShadowPass();
    }

    public static String missingPackFeatures() {
        return GltfShaderPackCompat.missingFeatures();
    }

    public static boolean isShaderPackInUse() {
        return GltfShaderPackCompat.isShaderPackInUse();
    }

    static void renderPrimitive(GltfModel model, GltfRenderState state,
                                GltfPrimitive primitive, Matrix4f view,
                                boolean mirrored, int packedLight, int packedOverlay, float dissolve) {
        GltfMaterial material = primitive.material();
        int face = mirrored ? flipFrontFace() : 0;

        try {
            ShaderInstance shader = configureNativeShader(primitive, packedLight, packedOverlay, nativeShader(primitive, dissolve != 0));
            RenderSystem.setShader(() -> shader);
            shader.getUniform("NormalMat").set(NATIVE_NORMAL.set(view).invert().transpose());
            var fade = dissolve == 0 ? null : shader.getUniform("Dissolve");
            if (fade != null) fade.set(dissolve);

            GltfGpuBuffer vertexBuffer;
            if (material.blends(GltfTransmission.usesScene())) {
                GltfDeformedGeometry geometry = deformedGeometry(model, state, primitive);
                vertexBuffer = primitive.sortedVertexBuffer(primitive.sortedIndices(
                        view, geometry.positions()));
            } else {
                vertexBuffer = primitive.vertexBuffer();
            }
            int poseTexture = GltfPoseBuffer.upload(model, state, primitive);
            vertexBuffer.drawWithShader(view, RenderSystem.getProjectionMatrix(), shader, 1, poseTexture);

            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            RenderSystem.enableCull();
        } finally {
            if (mirrored) GL11.glFrontFace(face);
        }
    }

    static int flipFrontFace() {
        int face = GL11.glGetInteger(GL11.GL_FRONT_FACE);
        GL11.glFrontFace(face == GL11.GL_CCW ? GL11.GL_CW : GL11.GL_CCW);
        return face;
    }

    public static boolean canInstance(GltfModel model) {
        return canInstance(model, GltfRenderOptions.DEFAULT);
    }

    public static boolean canInstance(GltfModel model, GltfRenderOptions options) {
        return !model.requiresCpuDeformation() && !drawsBlended(model, options) && GltfMaterialRenderers.find(model.location()) == null;
    }

    public static boolean canBatch(GltfModel model, GltfRenderOptions options) {
        return !model.requiresCpuDeformation() && GltfMaterialRenderers.find(model.location()) == null
                && (!drawsBlended(model, options) || GltfBlendQueue.target(model) != null);
    }

    static boolean drawsBlended(GltfModel model, GltfRenderOptions options) {
        return model.hasBlendedPrimitives(options) || model.hasTransmission(options) && !GltfTransmission.usesScene();
    }

    static ShaderInstance nativeShader(GltfPrimitive primitive, boolean dissolving) {
        return dissolving ? GltfShaders.dissolvingModelShader()
                : primitive.layered() ? GltfShaders.extendedModelShader()
                : primitive.extended() ? GltfShaders.surfaceModelShader() : GltfShaders.modelShader();
    }

    static ShaderInstance configureNativeShader(GltfPrimitive primitive, int packedLight, int packedOverlay, ShaderInstance shader) {
        GltfMaterial material = primitive.material();
        bindMaterialTextures(material);
        RenderSystem.enableDepthTest();
        if (material.doubleSided()) RenderSystem.disableCull(); else RenderSystem.enableCull();
        shader.getUniform("HasInstances").set(0);
        shader.getUniform("LightUV").set(packedLight & 65535, packedLight >>> 16 & 65535);
        shader.getUniform("OverlayUV").set(packedOverlay & 65535, packedOverlay >>> 16 & 65535);
        shader.getUniform("HasSkin").set(primitive.skinIndex() >= 0 ? 1 : 0);
        shader.getUniform("MorphCount").set(primitive.morphTargetCount());
        shader.getUniform("MorphStride").set(primitive.morphStride());
        shader.getUniform("PoseBase").set(0);
        RenderSystem.setShaderTexture(9, primitive.morphTexture());
        var surface = shader.getUniform("SurfaceAttributes");
        if (surface != null) surface.set(primitive.tangents() == null ? 0 : 1, primitive.additionalUvs().length);
        applyMaterialUniforms(shader, material);
        return shader;
    }

    static void bindMaterialTextures(GltfMaterial material) {
        bindTexture(0, material.baseColorTexture());
        bindTexture(1, material.metallicRoughnessTexture());
        bindTexture(3, material.normalTexture());
        bindTexture(4, material.occlusionTexture());
        bindTexture(5, material.emissiveTexture());
        decode(material.baseColorTexture());
        decode(material.emissiveTexture());
        RenderSystem.setShaderTexture(7, GltfEnvironmentTexture.LOCATION);
    }

    static void applyMaterialUniforms(ShaderInstance shader, GltfMaterial material) {
        boolean gui = drawsGui();
        int transmission = shader instanceof GltfExtendedShader extended ? GltfTransmission.prepare(extended, material) : 0;
        GltfTransmission.blendState(material, transmission);
        MaterialState previous = MATERIAL_STATES.get(shader);
        if (previous != null && previous.material == material && previous.gui == gui) return;
        shader.getUniform("GuiMode").set(gui ? 1 : 0);
        shader.getUniform("AlphaCutoff").set(
                material.alphaMode() == GltfMaterial.AlphaMode.MASK ? material.alphaCutoff()
                        : material.alphaMode() == GltfMaterial.AlphaMode.BLEND ? 1f / 255 : 0.0F);
        shader.getUniform("HasBaseColorTexture").set(material.baseColorTexture() == null ? 0 : 1);
        shader.getUniform("HasMetallicRoughnessTexture").set(material.metallicRoughnessTexture() == null ? 0 : 1);
        shader.getUniform("HasNormalTexture").set(material.normalTexture() == null ? 0 : 1);
        shader.getUniform("OcclusionSource").set(material.occlusionTexture() == null || material.occlusionStrength() == 0
                ? 0 : material.packedOcclusion() ? 2 : 1);
        shader.getUniform("HasEmissiveTexture").set(material.emissiveTexture() != null
                && (material.emissiveRed() != 0 || material.emissiveGreen() != 0 || material.emissiveBlue() != 0) ? 1 : 0);
        shader.getUniform("BaseColorDecodedSrgb").set(decodesSrgb(material.baseColorTexture()) ? 1 : 0);
        shader.getUniform("EmissiveDecodedSrgb").set(decodesSrgb(material.emissiveTexture()) ? 1 : 0);
        shader.getUniform("IsUnlit").set(material.unlit() ? 1 : 0);
        shader.getUniform("MetallicFactor").set(material.metallicFactor());
        shader.getUniform("BaseColorFactor").set(material.red(), material.green(), material.blue(), material.alpha());
        shader.getUniform("AlphaMode").set(material.alphaMode().ordinal());
        shader.getUniform("EnvironmentStrength").set(gui
                ? ModMetadata.GUI_ENVIRONMENT_STRENGTH : ModMetadata.ENVIRONMENT_STRENGTH);
        shader.getUniform("RoughnessFactor").set(material.roughnessFactor());
        shader.getUniform("NormalScale").set(material.normalScale());
        shader.getUniform("OcclusionStrength").set(material.occlusionStrength());
        float strength = material.extensions().emissiveStrength();
        shader.getUniform("EmissiveFactor").set(material.emissiveRed() * strength,
                material.emissiveGreen() * strength, material.emissiveBlue() * strength);
        shader.getUniform("TextureCoordinateSets").set(
                textureCoordinate(material.baseColorTexture()),
                textureCoordinate(material.metallicRoughnessTexture()),
                textureCoordinate(material.normalTexture()),
                textureCoordinate(material.occlusionTexture()));
        shader.getUniform("EmissiveTextureCoordinateSet").set(textureCoordinate(material.emissiveTexture()));
        setTextureTransform(shader, "BaseColor", material.baseColorTexture());
        setTextureTransform(shader, "MetallicRoughness", material.metallicRoughnessTexture());
        setTextureTransform(shader, "Normal", material.normalTexture());
        setTextureTransform(shader, "Occlusion", material.occlusionTexture());
        setTextureTransform(shader, "Emissive", material.emissiveTexture());
        MATERIAL_STATES.put(shader, new MaterialState(material, gui));
    }

    // An orthographic level view, as isometric camera mods use, is still the world.
    public static boolean drawsGui() {
        return isOrthographic(RenderSystem.getProjectionMatrix()) && !GltfWorldQueue.inLevel();
    }

    public static boolean isOrthographic(org.joml.Matrix4fc projection) {
        return Math.abs(projection.m33() - 1.0F) < 0.00001F && Math.abs(projection.m23()) < 0.00001F;
    }

    static void renderBufferedPrimitive(GltfModel model, GltfRenderState state,
                                        GltfPrimitive primitive, Matrix4f transform,
                                        PoseStack poseStack, MultiBufferSource buffers,
                                        int packedLight, int packedOverlay, boolean shadowPass, boolean pbr) {
        if (renderCustom(model, state, primitive, transform, poseStack, buffers, packedLight, packedOverlay)) {
            return;
        }
        GltfMaterial material = primitive.material();
        boolean blended = material.blends(pbr && GltfTransmission.usesScene());
        RenderType renderType = pbr ? GltfBufferedPbrTypes.get(primitive) : compatibleRenderType(material, shadowPass);
        if (!pbr && (shadowPass || GltfShaderPackCompat.isShaderPackInUse())
                && Platform.BATCHES_WITH_SHADER_PACKS && GltfClientConfig.SHADER_GEOMETRY_CACHE.get() && !blended
                && GltfShaderGeometryCache.canCache(primitive)
                && buffers.getClass() == MultiBufferSource.BufferSource.class
                && buffers instanceof MultiBufferSource.BufferSource source) {
            source.endBatch();
            try (GltfNativeState ignored = new GltfNativeState()) {
                renderType.setupRenderState();
                try {
                    GltfShaderGeometryCache.draw(model, state, primitive,
                            new Matrix4f(poseStack.last().pose()).mul(transform), packedLight, packedOverlay,
                            RenderSystem.getShader(), model.mirrored(primitive, state, transform));
                } finally {
                    renderType.clearRenderState();
                }
            }
            return;
        }
        VertexConsumer consumer = buffers.getBuffer(renderType);
        if (pbr && !(consumer instanceof com.mojang.blaze3d.vertex.BufferBuilder)) {
            pbr = false;
            consumer = buffers.getBuffer(compatibleRenderType(material, shadowPass));
        }
        poseStack.pushPose();
        try {
            Platform.multiply(poseStack, transform);
            Matrix4f pose = poseStack.last().pose();
            Matrix3f normalMatrix = new Matrix3f(pose).invert().transpose();
            GltfDeformedGeometry geometry = deformedGeometry(model, state, primitive);
            boolean mirrored = model.mirrored(primitive, state, transform);
            int[] orderedIndices = primitive.windingIndices(blended && !shadowPass
                    ? primitive.sortedIndices(SORT_VIEW.set(RenderSystem.getModelViewMatrix()).mul(pose), geometry.positions()) : primitive.indices(), mirrored);
            GltfRenderMetrics.triangles(orderedIndices.length / 3);
            if (!pbr && (shadowPass || GltfShaderPackCompat.isShaderPackInUse())
                    && consumer instanceof com.mojang.blaze3d.vertex.BufferBuilder shaderBuilder
                    && GltfShaderStreamWriter.append(shaderBuilder, primitive, geometry, pose, normalMatrix,
                    packedLight, packedOverlay, GltfShaderPackCompat.captureEntityState(), orderedIndices,
                    blended && !shadowPass, mirrored)) return;
            if (!shadowPass && (pbr || !GltfShaderPackCompat.isShaderPackInUse())
                    && consumer instanceof com.mojang.blaze3d.vertex.BufferBuilder builder
                    && GltfStreamWriter.append(builder, primitive, geometry, pose, normalMatrix,
                    orderedIndices, packedLight, packedOverlay, pbr)) {
                GltfRenderMetrics.buffered(true, (long) orderedIndices.length * GltfStreamWriter.stride(primitive, pbr));
                return;
            }
            GltfRenderMetrics.buffered(false, 0);
            GltfRenderMetrics.stream(orderedIndices.length, orderedIndices.length);
            float[] uvs = primitive.compatibleUvs();
            boolean baked = GltfShaderMaterialTextures.bakesTint(material);
            Vector3f normal = new Vector3f();
            for (int index : orderedIndices) {
                int vectorOffset = index * 3;
                int textureOffset = index * 2;
                float u = uvs[textureOffset];
                float v = uvs[textureOffset + 1];
                normalMatrix.transform(geometry.normals()[vectorOffset], geometry.normals()[vectorOffset + 1],
                        geometry.normals()[vectorOffset + 2], normal);
                if (normal.lengthSquared() > 0.0F) normal.normalize();
                int colorOffset = index * 4;
                Vertices.entity(consumer, pose, geometry.positions()[vectorOffset], geometry.positions()[vectorOffset + 1],
                        geometry.positions()[vectorOffset + 2],
                        GltfMaterial.srgb(primitive.colors()[colorOffset] * (baked ? 1 : material.compatibleRed())),
                        GltfMaterial.srgb(primitive.colors()[colorOffset + 1] * (baked ? 1 : material.compatibleGreen())),
                        GltfMaterial.srgb(primitive.colors()[colorOffset + 2] * (baked ? 1 : material.compatibleBlue())),
                        primitive.colors()[colorOffset + 3] * material.compatibleAlpha(), u, v, packedOverlay,
                        material.unlit() ? 15728880 : packedLight, normal.x, normal.y, normal.z);
            }
        } finally {
            poseStack.popPose();
        }
    }

    static GltfDeformedGeometry deformedGeometry(GltfModel model, GltfRenderState state,
                                                  GltfPrimitive primitive) {
        if (primitive.skinIndex() < 0 && primitive.morphTargetCount() == 0) {
            return primitive.baseGeometry();
        }
        primitive = primitive.poseSource();
        GltfDeformedGeometry cached = state.cachedDeformedGeometry(primitive);
        if (cached != null) {
            return cached;
        }
        float[] skinMatrices = primitive.skinIndex() >= 0 ? model.skinMatrices(primitive, state) : null;
        GltfDeformedGeometry geometry = deformGeometry(
                primitive, skinMatrices, state.morphWeights()[primitive.nodeIndex()]);
        state.cacheDeformedGeometry(primitive, geometry);
        return geometry;
    }

    static GltfDeformedGeometry deformGeometry(GltfPrimitive primitive, float[] skinMatrixValues,
                                                        float[] morphWeights) {
        if (skinMatrixValues == null && primitive.morphTargetCount() == 0) {
            return primitive.baseGeometry();
        }
        float[] positions = primitive.positions().clone();
        float[] normals = primitive.normals().clone();
        float[] tangents = primitive.tangents() == null ? null : primitive.tangents().clone();
        int targetCount = Math.min(primitive.morphTargetCount(), morphWeights.length);
        for (int target = 0; target < targetCount; target++) {
            float weight = morphWeights[target];
            if (weight == 0.0F) {
                continue;
            }
            float[] morphPositions = primitive.morphPositions()[target];
            float[] morphNormals = target < primitive.morphNormals().length ? primitive.morphNormals()[target] : null;
            for (int offset = 0; offset < positions.length; offset++) {
                positions[offset] += morphPositions[offset] * weight;
                if (morphNormals != null) {
                    normals[offset] += morphNormals[offset] * weight;
                }
            }
            if (tangents != null && primitive.morphTangents() != null) {
                float[] morph = primitive.morphTangents()[target];
                for (int offset = 0; offset < morph.length; offset++) {
                    tangents[offset / 3 * 4 + offset % 3] += morph[offset] * weight;
                }
            }
        }
        if (tangents != null && skinMatrixValues != null) skinTangents(primitive, skinMatrixValues, tangents);
        if (skinMatrixValues != null) {
            for (int index = 0; index < positions.length / 3; index++) {
                int vectorOffset = index * 3;
                int jointOffset = index * 4;
                float px = positions[vectorOffset], py = positions[vectorOffset + 1], pz = positions[vectorOffset + 2];
                float nx = normals[vectorOffset], ny = normals[vectorOffset + 1], nz = normals[vectorOffset + 2];
                float sx = 0, sy = 0, sz = 0, snx = 0, sny = 0, snz = 0;
                for (int influence = 0; influence < 4; influence++) {
                    float weight = primitive.weights()[jointOffset + influence];
                    if (weight == 0.0F) {
                        continue;
                    }
                    int matrix = (int) primitive.joints()[jointOffset + influence] * 16;
                    float[] m = skinMatrixValues;
                    sx += weight * (m[matrix] * px + m[matrix + 4] * py + m[matrix + 8] * pz + m[matrix + 12]);
                    sy += weight * (m[matrix + 1] * px + m[matrix + 5] * py + m[matrix + 9] * pz + m[matrix + 13]);
                    sz += weight * (m[matrix + 2] * px + m[matrix + 6] * py + m[matrix + 10] * pz + m[matrix + 14]);
                    snx += weight * (m[matrix] * nx + m[matrix + 4] * ny + m[matrix + 8] * nz);
                    sny += weight * (m[matrix + 1] * nx + m[matrix + 5] * ny + m[matrix + 9] * nz);
                    snz += weight * (m[matrix + 2] * nx + m[matrix + 6] * ny + m[matrix + 10] * nz);
                }
                positions[vectorOffset] = sx;
                positions[vectorOffset + 1] = sy;
                positions[vectorOffset + 2] = sz;
                float squaredLength = snx * snx + sny * sny + snz * snz;
                if (squaredLength > 0.0F) {
                    float inverseLength = (float) (1.0 / Math.sqrt(squaredLength));
                    snx *= inverseLength;
                    sny *= inverseLength;
                    snz *= inverseLength;
                }
                normals[vectorOffset] = snx;
                normals[vectorOffset + 1] = sny;
                normals[vectorOffset + 2] = snz;
            }
        } else {
            Vector3f normal = new Vector3f();
            for (int offset = 0; offset < normals.length; offset += 3) {
                normal.set(normals[offset], normals[offset + 1], normals[offset + 2]);
                if (normal.lengthSquared() > 0.0F) {
                    normal.normalize();
                    normals[offset] = normal.x;
                    normals[offset + 1] = normal.y;
                    normals[offset + 2] = normal.z;
                }
            }
        }
        return new GltfDeformedGeometry(positions, normals, tangents);
    }

    private static void skinTangents(GltfPrimitive primitive, float[] matrices, float[] tangents) {
        Matrix3f skin = new Matrix3f();
        Vector3f tangent = new Vector3f();
        for (int offset = 0; offset < tangents.length; offset += 4) {
            skin.zero();
            for (int influence = 0; influence < 4; influence++) {
                float weight = primitive.weights()[offset + influence];
                if (weight == 0) continue;
                int m = (int) primitive.joints()[offset + influence] * 16;
                skin.m00(skin.m00() + weight * matrices[m]).m01(skin.m01() + weight * matrices[m + 1])
                        .m02(skin.m02() + weight * matrices[m + 2]).m10(skin.m10() + weight * matrices[m + 4])
                        .m11(skin.m11() + weight * matrices[m + 5]).m12(skin.m12() + weight * matrices[m + 6])
                        .m20(skin.m20() + weight * matrices[m + 8]).m21(skin.m21() + weight * matrices[m + 9])
                        .m22(skin.m22() + weight * matrices[m + 10]);
            }
            skin.transform(tangent.set(tangents[offset], tangents[offset + 1], tangents[offset + 2]));
            tangents[offset] = tangent.x;
            tangents[offset + 1] = tangent.y;
            tangents[offset + 2] = tangent.z;
            if (skin.determinant() < 0) tangents[offset + 3] = -tangents[offset + 3];
        }
    }

    public static void renderOutline(ResourceLocation id, PoseStack stack, GltfRenderOptions options,
                                     net.minecraft.client.renderer.OutlineBufferSource outlines) {
        RenderSystem.assertOnRenderThread();
        GltfModel model = GltfModelManager.getInstance().findModel(id);
        if (model == null || !drawsUndithered(options)) return;
        var state = model.renderState(options);
        Matrix4f root = options.transform(OUTLINE_ROOT.set(stack.last().pose()));
        Matrix4f transform = OUTLINE_POSE;
        for (GltfPrimitive primitive : model.primitives(options)) {
            if (!state.visibleNodes().get(primitive.nodeIndex())) continue;
            GltfMaterial material = primitive.material();
            boolean opaque = material.alphaMode() == GltfMaterial.AlphaMode.OPAQUE;
            if (!opaque && material.alpha() <= 0) continue;
            ResourceLocation texture = opaque || material.baseColorTexture() == null
                    ? WHITE_TEXTURE : material.baseColorTexture().texture();
            VertexConsumer sink = outlines.getBuffer(RenderType.outline(texture));
            float[] positions = deformedGeometry(model, state, primitive).positions();
            float[] uv = primitive.compatibleUvs();
            for (Matrix4f instance : primitive.instances()) {
                root.mul(state.transforms()[primitive.nodeIndex()], transform).mul(instance);
                int[] indices = primitive.indices();
                for (int triangle = 0; triangle < indices.length; triangle += 3) {
                    // Vanilla's outline pipeline consumes quads.
                    for (int corner = 0; corner < 4; corner++) {
                        int i = indices[triangle + Math.min(corner, 2)];
                        Vertices.textured(sink, transform, positions[i * 3], positions[i * 3 + 1], positions[i * 3 + 2], uv[i * 2], uv[i * 2 + 1]);
                    }
                }
            }
        }
    }

    // The model must already be drawn, because the glint only touches its visible surface.
    public static void renderGlint(ResourceLocation id, PoseStack stack, GltfRenderOptions options, MultiBufferSource buffers) {
        RenderSystem.assertOnRenderThread();
        GltfModel model = GltfModelManager.getInstance().findModel(id);
        if (model == null || isRenderingShadowPass()) return;
        var state = model.renderState(options);
        Matrix4f root = options.transform(new Matrix4f(stack.last().pose()));
        Matrix4f transform = new Matrix4f();
        VertexConsumer sink = buffers.getBuffer(GltfRenderTypes.glint());
        for (GltfPrimitive primitive : model.primitives(options)) {
            if (!state.visibleNodes().get(primitive.nodeIndex())) continue;
            float[] positions = deformedGeometry(model, state, primitive).positions(), uv = primitive.compatibleUvs();
            for (Matrix4f instance : primitive.instances()) {
                Matrix4f node = state.transforms()[primitive.nodeIndex()];
                root.mul(node, transform).mul(instance);
                for (int index : primitive.windingIndices(primitive.indices(), model.mirrored(primitive, state, new Matrix4f(node).mul(instance)))) {
                    Vertices.textured(sink, transform, positions[index * 3], positions[index * 3 + 1], positions[index * 3 + 2], uv[index * 2], uv[index * 2 + 1]);
                }
            }
        }
    }

    static RenderType compatibleRenderType(GltfMaterial material, boolean shadowPass) {
        ResourceLocation texture = material.baseColorTexture() == null
                ? WHITE_TEXTURE : material.baseColorTexture().texture();
        if (GltfShaderPackCompat.isShaderPackInUse() || shadowPass)
            texture = GltfShaderMaterialTextures.texture(material, texture);
        if (material.blends(false) && !shadowPass) {
            return GltfRenderTypes.translucent(texture, material.doubleSided());
        }
        if (material.alphaMode() == GltfMaterial.AlphaMode.MASK || shadowPass) {
            return GltfRenderTypes.cutout(texture, material.doubleSided());
        }
        return GltfRenderTypes.opaque(texture, material.doubleSided());
    }

    static float primitiveDistanceSquared(GltfModel model, GltfRenderState state, GltfPrimitive primitive,
                                          Matrix4f transform, Matrix4f pose) {
        float[] box = state.primitiveBounds(model, primitive);
        Vector3f center = SORT_CENTER.set(box[0] + box[3], box[1] + box[4], box[2] + box[5]).mul(0.5f);
        transform.transformPosition(center);
        pose.transformPosition(center);
        return center.lengthSquared();
    }

    private static boolean renderCustom(GltfModel model, GltfRenderState state, GltfPrimitive primitive,
                                        Matrix4f transform, PoseStack poseStack, MultiBufferSource buffers,
                                        int packedLight, int packedOverlay) {
        GltfMaterialRenderer renderer = GltfMaterialRenderers.find(model.location());
        if (renderer == null) {
            return false;
        }
        GltfDeformedGeometry geometry = deformedGeometry(model, state, primitive);
        PoseStack customPose = new PoseStack();
        customPose.last().pose().set(poseStack.last().pose()).mul(transform);
        customPose.last().normal().set(new Matrix3f(customPose.last().pose()).invert().transpose());
        int[] indices = primitive.windingIndices(primitive.material().alphaMode() == GltfMaterial.AlphaMode.BLEND
                ? primitive.sortedIndices(SORT_VIEW.set(RenderSystem.getModelViewMatrix()).mul(customPose.last().pose()), geometry.positions()) : primitive.indices(),
                model.mirrored(primitive, state, transform));
        return renderer.render(new GltfMaterialRenderContext(model.location(), primitive.material(),
                FloatBuffer.wrap(geometry.positions()), FloatBuffer.wrap(geometry.normals()),
                FloatBuffer.wrap(primitive.colors()), FloatBuffer.wrap(primitive.textureCoordinates()),
                FloatBuffer.wrap(primitive.secondaryTextureCoordinates()), IntBuffer.wrap(indices),
                customPose, buffers, packedLight, packedOverlay,
                GltfShaderPackCompat.isShaderPackInUse(), GltfShaderPackCompat.isRenderingShadowPass(),
                geometry.tangents() == null ? null : FloatBuffer.wrap(geometry.tangents()),
                java.util.Arrays.stream(primitive.additionalUvs()).map(FloatBuffer::wrap).toList()));
    }

    private record RenderCall(GltfPrimitive primitive, Matrix4f transform, float distanceSquared) {
    }

    private static void bindTexture(int unit, GltfTextureInfo texture) {
        if (texture != null) RenderSystem.setShaderTexture(unit, texture.texture());
        else if (GltfModelShader.direct()) RenderSystem.setShaderTexture(unit, 0);
        else RenderSystem.setShaderTexture(unit, WHITE_TEXTURE);
    }

    // Vertex colours and buffer layouts depend on the pack, and cached buffers would keep its old programs alive.
    static void shaderPackChanged() {
        GltfStreamWriter.clear();
        GltfShaderStreamWriter.clear();
        GltfCompatibleBatch.clearCaches();
        GltfShaderGeometryCache.clear();
    }

    static void textureChanged(ResourceLocation id, boolean sharper) {
        MATERIAL_STATES.clear();
        GltfShaders.invalidateMaterials();
        GltfImpostors.invalidate(id);
        // A finished icon stays sharp after its texture is released.
        if (sharper) GltfGuiIconCache.invalidate(id);
        GltfShaderMaterialTextures.invalidate(id);
    }

    static void clearStateCaches() {
        GltfGuiIconCache.clear();
        GltfWorldQueue.reset();
        GltfBlendQueue.cancelWorld();
        GltfTransmission.clear();
        GltfTranslucentTerrain.clear();
        GltfOcclusion.clear();
        GltfImpostors.clear();
        GltfShaders.invalidateMaterials();
        GltfDebugDraw.clear();
        GltfGpuTiming.release();
        GltfNativeBatch.clearPool();
        MATERIAL_STATES.clear();
        GltfBufferedPbrTypes.clear();
        GltfRenderTypes.clear();
        GltfStreamWriter.clear();
        GltfShaderStreamWriter.clear();
        GltfGpuBufferPool.clear();
        GltfInstanceBuffer.clear();
        GltfCompatibleBatch.clearCaches();
        GltfShaderGeometryCache.clear();
        GltfShaderMaterialTextures.clear();
    }

    private static int textureCoordinate(GltfTextureInfo texture) {
        return texture == null ? 0 : texture.textureCoordinate();
    }

    static void decode(GltfTextureInfo texture) {
        if (texture != null && Minecraft.getInstance().getTextureManager().getTexture(texture.texture())
                instanceof GltfUploadedTexture uploaded) uploaded.decode(true);
    }

    static boolean decodesSrgb(GltfTextureInfo texture) {
        return texture != null && Minecraft.getInstance().getTextureManager().getTexture(texture.texture())
                instanceof GltfUploadedTexture uploaded && uploaded.decodesSrgb();
    }

    private static void setTextureTransform(ShaderInstance shader, String prefix, GltfTextureInfo texture) {
        if (texture == null) {
            shader.getUniform(prefix + "UvTransform").set(0.0F, 0.0F, 1.0F, 1.0F);
            shader.getUniform(prefix + "UvRotation").set(0.0F);
        } else {
            shader.getUniform(prefix + "UvTransform").set(
                    texture.offsetX(), texture.offsetY(), texture.scaleX(), texture.scaleY());
            shader.getUniform(prefix + "UvRotation").set(texture.rotation());
        }
    }

    private record MaterialState(GltfMaterial material, boolean gui) {
    }
}
