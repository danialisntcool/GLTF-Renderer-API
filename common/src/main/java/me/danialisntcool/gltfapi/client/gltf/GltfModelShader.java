package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.platform.Platform;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.lwjgl.opengl.GL11;

import org.lwjgl.opengl.GL20;
import org.lwjgl.system.MemoryStack;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;

// Sends only uniforms and textures that changed. Vanilla sends all of them for every draw and unbinds them again.
public class GltfModelShader extends ShaderInstance {
    private static final int UNITS = 12;
    private static final int INSTANCE_UNIT = 8;
    private static final int[] BOUND = new int[UNITS];
    private static long boundScope = -1;

    private final Uniform[] uniforms;
    private final int[] offsets;
    private final int[] sent;
    private final int units;
    private boolean sentBefore;

    public GltfModelShader(ResourceProvider resources, ResourceLocation location, VertexFormat format) throws IOException {
        super(resources, location, format);
        int program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        GlStateManager._glUseProgram(getId());
        var found = new ArrayList<Uniform>();
        int mask = 0, size = 0;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var length = stack.mallocInt(1);
            var type = stack.mallocInt(1);
            for (int index = GL20.glGetProgrami(getId(), GL20.GL_ACTIVE_UNIFORMS) - 1; index >= 0; index--) {
                String name = GL20.glGetActiveUniform(getId(), index, length, type);
                Uniform uniform = getUniform(name);
                if (uniform != null) {
                    found.add(uniform);
                    size += uniform.getCount();
                } else if (name.startsWith("Sampler")) {
                    int unit = Integer.parseInt(name.substring(7));
                    GL20.glUniform1i(GL20.glGetUniformLocation(getId(), name), unit);
                    if (unit != INSTANCE_UNIT) mask |= 1 << unit;
                }
            }
        } finally {
            GlStateManager._glUseProgram(program);
        }
        units = mask;
        uniforms = found.toArray(Uniform[]::new);
        offsets = new int[uniforms.length];
        for (int index = 1; index < uniforms.length; index++) offsets[index] = offsets[index - 1] + uniforms[index - 1].getCount();
        sent = new int[size];
    }

    // Shader packs hook the vanilla call, so it stays in charge while one is active.
    static boolean direct() {
        return !GltfShaderPackCompat.isShaderPackInUse();
    }

    static void forgetTextures() {
        boundScope = -1;
    }

    @Override
    public void apply() {
        Platform.prepareShader(this);
        if (!direct()) {
            sentBefore = false;
            forgetTextures();
            super.apply();
            return;
        }
        RenderSystem.assertOnRenderThread();
        GlStateManager._glUseProgram(getId());
        bindTextures();
        for (int index = 0; index < uniforms.length; index++) {
            if (changed(uniforms[index], offsets[index]) || !sentBefore) uniforms[index].upload();
        }
        sentBefore = true;
    }

    private void bindTextures() {
        long scope = GltfNativeState.scope();
        if (scope == 0 || boundScope != scope) Arrays.fill(BOUND, -1);
        boundScope = scope;
        int active = GlStateManager._getActiveTexture();
        for (int unit = 0; unit < UNITS; unit++) {
            if ((units & 1 << unit) == 0) continue;
            int texture = RenderSystem.getShaderTexture(unit);
            // Zero marks a map this material does not have. Its sampler is never read.
            if (texture == 0 || BOUND[unit] == texture) continue;
            GltfNativeState.beforeBind(unit);
            GlStateManager._bindTexture(texture);
            BOUND[unit] = texture;
        }
        GlStateManager._activeTexture(active);
    }

    private boolean changed(Uniform uniform, int offset) {
        boolean changed = false;
        int count = uniform.getCount();
        if (uniform.getType() <= 3) {
            var values = uniform.getIntBuffer();
            for (int index = 0; index < count; index++) {
                int value = values.get(index);
                changed |= sent[offset + index] != value;
                sent[offset + index] = value;
            }
        } else {
            var values = uniform.getFloatBuffer();
            for (int index = 0; index < count; index++) {
                int value = Float.floatToRawIntBits(values.get(index));
                changed |= sent[offset + index] != value;
                sent[offset + index] = value;
            }
        }
        return changed;
    }

    @Override
    public void clear() {
        if (!direct()) {
            super.clear();
            return;
        }
        // An open GltfNativeState restores the program and the textures once for all draws inside it.
        if (GltfNativeState.scope() == 0) GlStateManager._glUseProgram(0);
    }
}
