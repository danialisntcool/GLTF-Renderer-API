package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import net.minecraft.client.renderer.ShaderInstance;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

final class GltfNativeState implements AutoCloseable {
    private static long counter, current;
    private final long outer = current;

    // Zero outside of any saved state. Bindings made in one scope stay valid until it changes.
    static long scope() {
        return current;
    }
    private final ShaderInstance shader = RenderSystem.getShader();
    private final int program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
    private final int vertexArray = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
    private final int arrayBuffer = GL11.glGetInteger(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER_BINDING);
    private final int activeTexture = GlStateManager._getActiveTexture();
    private final boolean blend = GL11.glIsEnabled(GL11.GL_BLEND);
    private final boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
    private final boolean cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
    private final boolean depthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
    private final int depthFunction = GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
    private final int sourceRgb = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB);
    private final int targetRgb = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
    private final int sourceAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA);
    private final int targetAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
    private final int[] shaderTextures;
    private final int[] textureBindings;
    private int bufferTextureBinding;
    private static final int UNSAVED = -2;
    private static GltfNativeState open;
    private final GltfNativeState parent = open;

    GltfNativeState() {
        this(10);
    }

    GltfNativeState(int textureUnits) {
        this(textureUnits, false);
    }

    private GltfNativeState(int textureUnits, boolean onDemand) {
        shaderTextures = new int[textureUnits];
        textureBindings = new int[textureUnits];
        for (int unit = 0; unit < shaderTextures.length; unit++) {
            shaderTextures[unit] = RenderSystem.getShaderTexture(unit);
            textureBindings[unit] = UNSAVED;
        }
        bufferTextureBinding = UNSAVED;
        open = this;
        current = ++counter;
        if (onDemand) return;
        for (int unit = 0; unit < textureUnits; unit++) save(unit);
        if (textureUnits >= 9) saveBuffer();
        GlStateManager._activeTexture(activeTexture);
    }

    // For draws with this mod's own shaders, which report every unit before they bind it.
    static GltfNativeState forModels() {
        return new GltfNativeState(10, GltfModelShader.direct());
    }

    // Leaves the unit active.
    static void beforeBind(int unit) {
        GlStateManager._activeTexture(GL13.GL_TEXTURE0 + unit);
        if (open != null && unit < open.textureBindings.length) open.save(unit);
    }

    static void beforeBufferBind() {
        GlStateManager._activeTexture(GL13.GL_TEXTURE0 + 8);
        if (open != null) open.saveBuffer();
    }

    private void save(int unit) {
        if (textureBindings[unit] != UNSAVED) return;
        GlStateManager._activeTexture(GL13.GL_TEXTURE0 + unit);
        textureBindings[unit] = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
    }

    private void saveBuffer() {
        if (bufferTextureBinding != UNSAVED) return;
        GlStateManager._activeTexture(GL13.GL_TEXTURE0 + 8);
        bufferTextureBinding = GL11.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER);
    }

    private static long lightFrame = -1;
    private static int lightTexture;

    // The first call of a frame also sets the filter of the light map, which binds it to the active unit.
    static void useWorldLight() {
        var renderer = net.minecraft.client.Minecraft.getInstance().gameRenderer;
        if (lightFrame != GltfFrame.index()) {
            beforeBind(GlStateManager._getActiveTexture() - GL13.GL_TEXTURE0);
            renderer.lightTexture().turnOnLightLayer();
            GltfModelShader.forgetTextures();
            lightTexture = RenderSystem.getShaderTexture(2);
            lightFrame = GltfFrame.index();
        } else RenderSystem.setShaderTexture(2, lightTexture);
        renderer.overlayTexture().setupOverlayColor();
        RenderSystem.setShaderTexture(6, RenderSystem.getShaderTexture(1));
    }

    // Vanilla skips its blend setup while this mode is the last one applied. A stale "opaque" entry would override the next draw.
    private static final com.mojang.blaze3d.shaders.BlendMode VANILLA_BLEND = new com.mojang.blaze3d.shaders.BlendMode(
            GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL14.GL_FUNC_ADD);

    @Override
    public void close() {
        GltfExtendedShader.restoreLayers();
        current = outer == 0 ? 0 : ++counter;
        open = parent;
        VANILLA_BLEND.apply();
        for (int unit = 0; unit < shaderTextures.length; unit++) {
            RenderSystem.setShaderTexture(unit, shaderTextures[unit]);
            if (textureBindings[unit] == UNSAVED) continue;
            GlStateManager._activeTexture(GL13.GL_TEXTURE0 + unit);
            GlStateManager._bindTexture(textureBindings[unit]);
        }
        if (bufferTextureBinding >= 0) {
            GlStateManager._activeTexture(GL13.GL_TEXTURE0 + 8);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, bufferTextureBinding);
        }
        GlStateManager._activeTexture(activeTexture);
        RenderSystem.blendFuncSeparate(sourceRgb, targetRgb, sourceAlpha, targetAlpha);
        if (blend) RenderSystem.enableBlend(); else RenderSystem.disableBlend();
        if (depth) RenderSystem.enableDepthTest(); else RenderSystem.disableDepthTest();
        if (cull) RenderSystem.enableCull(); else RenderSystem.disableCull();
        RenderSystem.depthMask(depthMask);
        RenderSystem.depthFunc(depthFunction);
        RenderSystem.setShader(() -> shader);
        GlStateManager._glUseProgram(program);
        GlStateManager._glBindVertexArray(vertexArray);
        GlStateManager._glBindBuffer(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, arrayBuffer);
        BufferUploader.invalidate();
    }
}
