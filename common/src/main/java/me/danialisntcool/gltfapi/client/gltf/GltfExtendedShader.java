package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.system.MemoryStack;

import java.io.IOException;

import static me.danialisntcool.gltfapi.client.gltf.GltfMaterialExtensions.*;

public final class GltfExtendedShader extends GltfModelShader {
    // Minecraft and RenderSystem only track the first twelve texture units.
    private static final int FIRST_UNIT = 12;
    private static final String[] SAMPLERS = {"LayerClearcoat", "LayerClearcoatRoughness", "LayerClearcoatNormal",
            "LayerTransmission", "LayerThickness", "LayerSheenColor", "LayerSheenRoughness", "LayerSpecular",
            "LayerSpecularColor", "SceneColor"};
    private static final int SCENE = 9;
    private static final int FACTORS = TEXTURES * 2;
    private static final int VECTORS = FACTORS + 5;
    private final int layers;
    private static final int[] PREVIOUS = new int[SAMPLERS.length];
    private static final int[] BOUND = new int[SAMPLERS.length];
    private static long boundScope;
    private final float[] values = new float[VECTORS * 4];
    private GltfMaterial material;
    private GltfMaterial uploaded;
    private int sceneTexture;

    public GltfExtendedShader(ResourceProvider resources, ResourceLocation location, VertexFormat format) throws IOException {
        super(resources, location, format);
        int program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        GlStateManager._glUseProgram(getId());
        try {
            for (int index = 0; index < SAMPLERS.length; index++) {
                GL20.glUniform1i(GL20.glGetUniformLocation(getId(), SAMPLERS[index]), FIRST_UNIT + index);
            }
            layers = GL20.glGetUniformLocation(getId(), "Layers");
        } finally {
            GlStateManager._glUseProgram(program);
        }
    }

    void select(GltfMaterial material, int sceneTexture) {
        this.material = material;
        this.sceneTexture = sceneTexture;
        GltfRenderer.decode(material.extensions().texture(SHEEN_COLOR));
        GltfRenderer.decode(material.extensions().texture(SPECULAR_COLOR));
        getUniform("LayerFlags").set(flags(material));
        getUniform("RefractionRatio").set(1 / Math.max(1, material.extensions().ior()));
    }

    public void invalidate() {
        uploaded = null;
    }

    private static int flags(GltfMaterial material) {
        var ext = material.extensions();
        int flags = 0;
        for (int slot = 0; slot < TEXTURES; slot++) {
            if (ext.texture(slot) != null) flags |= 1 << slot;
        }
        if (ext.clearcoat().factor() > 0) flags |= 1 << 9;
        if (ext.sheen().active()) flags |= 1 << 10;
        if (GltfRenderer.decodesSrgb(ext.texture(SHEEN_COLOR))) flags |= 1 << 11;
        if (GltfRenderer.decodesSrgb(ext.texture(SPECULAR_COLOR))) flags |= 1 << 12;
        if (shared(ext, CLEARCOAT, CLEARCOAT_ROUGHNESS)) flags |= 1 << 13;
        if (shared(ext, TRANSMISSION, THICKNESS)) flags |= 1 << 14;
        if (shared(ext, SHEEN_COLOR, SHEEN_ROUGHNESS)) flags |= 1 << 15;
        if (shared(ext, SPECULAR_COLOR, SPECULAR)) flags |= 1 << 16;
        var coat = ext.texture(CLEARCOAT_NORMAL);
        if (coat != null && (material.normalTexture() == null
                || material.normalTexture().textureCoordinate() == coat.textureCoordinate())) flags |= 1 << 17;
        return flags;
    }

    private static boolean shared(GltfMaterialExtensions ext, int first, int second) {
        var info = ext.texture(first);
        return info != null && info.equals(ext.texture(second));
    }

    static void pack(GltfMaterial material, float[] values) {
        var ext = material.extensions();
        for (int slot = 0; slot < TEXTURES; slot++) {
            GltfTextureInfo info = ext.texture(slot);
            int offset = slot * 8;
            if (info == null) {
                java.util.Arrays.fill(values, offset, offset + 8, 0);
                continue;
            }
            float sine = (float) Math.sin(info.rotation());
            float cosine = (float) Math.cos(info.rotation());
            values[offset] = cosine * info.scaleX();
            values[offset + 1] = sine * info.scaleY();
            values[offset + 2] = -sine * info.scaleX();
            values[offset + 3] = cosine * info.scaleY();
            values[offset + 4] = info.offsetX();
            values[offset + 5] = info.offsetY();
            values[offset + 6] = info.textureCoordinate();
        }
        var coat = ext.clearcoat();
        var volume = ext.volume();
        put(values, 0, coat.factor(), coat.roughness(), coat.normalScale(),
                material.transmissive() ? ext.transmission().factor() : 0);
        put(values, 1, volume.thickness(), ext.dielectricReflectance(), ext.specular().factor(),
                Math.max(0, Math.min(1, ext.ior() * 2 - 2)));
        put(values, 2, Volume.absorption(volume.attenuationRed(), volume.attenuationDistance()),
                Volume.absorption(volume.attenuationGreen(), volume.attenuationDistance()),
                Volume.absorption(volume.attenuationBlue(), volume.attenuationDistance()), 0);
        put(values, 3, ext.sheen().red(), ext.sheen().green(), ext.sheen().blue(), ext.sheen().roughness());
        put(values, 4, ext.specular().red(), ext.specular().green(), ext.specular().blue(), 0);
    }

    private static void put(float[] values, int row, float x, float y, float z, float w) {
        int offset = (FACTORS + row) * 4;
        values[offset] = x;
        values[offset + 1] = y;
        values[offset + 2] = z;
        values[offset + 3] = w;
    }

    @Override
    public void apply() {
        super.apply();
        if (material == null) return;
        if (uploaded != material) {
            pack(material, values);
            try (MemoryStack stack = MemoryStack.stackPush()) {
                GL20.glUniform4fv(layers, stack.floats(values));
            }
            uploaded = material;
        }
        if (boundScope != GltfNativeState.scope()) restoreLayers();
        boundScope = GltfNativeState.scope();
        int active = GlStateManager._getActiveTexture();
        for (int index = 0; index < SAMPLERS.length; index++) {
            int texture = texture(index);
            if (texture == 0 || BOUND[index] == texture) continue;
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + FIRST_UNIT + index);
            if (BOUND[index] == 0) PREVIOUS[index] = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            BOUND[index] = texture;
        }
        GL13.glActiveTexture(active);
    }

    static void restoreLayers() {
        int active = GlStateManager._getActiveTexture();
        for (int index = 0; index < BOUND.length; index++) {
            if (BOUND[index] == 0) continue;
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + FIRST_UNIT + index);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, PREVIOUS[index]);
            BOUND[index] = 0;
        }
        GL13.glActiveTexture(active);
    }

    private int texture(int index) {
        if (index == SCENE) return sceneTexture;
        GltfTextureInfo info = material.extensions().texture(index);
        return info == null ? 0 : Minecraft.getInstance().getTextureManager().getTexture(info.texture()).getId();
    }

    @Override
    public void clear() {
        super.clear();
        if (GltfNativeState.scope() == 0) restoreLayers();
    }
}
