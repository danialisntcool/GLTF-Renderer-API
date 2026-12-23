package me.danialisntcool.gltfapi.client.render;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class GltfRenderTypes extends RenderStateShard {
    private static final Map<Key, RenderType> CACHE = new ConcurrentHashMap<>();

    private GltfRenderTypes() {
        super("gltf_render_types", () -> {}, () -> {});
    }

    private static RenderType glint;

    public static RenderType glint() {
        if (glint == null) glint = RenderType.create("gltf_glint", DefaultVertexFormat.POSITION_TEX, VertexFormat.Mode.TRIANGLES, 256,
                false, false, RenderType.CompositeState.builder()
                        .setShaderState(RENDERTYPE_ENTITY_GLINT_DIRECT_SHADER)
                        .setTextureState(new TextureStateShard(net.minecraft.client.renderer.entity.ItemRenderer.ENCHANTED_GLINT_ITEM, true, false))
                        .setWriteMaskState(COLOR_WRITE).setCullState(CULL).setDepthTestState(LEQUAL_DEPTH_TEST)
                        .setTransparencyState(GLINT_TRANSPARENCY).setTexturingState(ENTITY_GLINT_TEXTURING)
                        .setLayeringState(POLYGON_OFFSET_LAYERING).createCompositeState(false));
        return glint;
    }

    public static void forget(ResourceLocation texture) {
        CACHE.keySet().removeIf(key -> key.texture().equals(texture));
    }

    public static void clear() {
        CACHE.clear();
    }

    public static RenderType opaque(ResourceLocation texture, boolean doubleSided) {
        return CACHE.computeIfAbsent(new Key(texture, Alpha.OPAQUE, doubleSided), GltfRenderTypes::create);
    }

    public static RenderType cutout(ResourceLocation texture, boolean doubleSided) {
        return CACHE.computeIfAbsent(new Key(texture, Alpha.CUTOUT, doubleSided), GltfRenderTypes::create);
    }

    public static RenderType translucent(ResourceLocation texture, boolean doubleSided) {
        return CACHE.computeIfAbsent(new Key(texture, Alpha.TRANSLUCENT, doubleSided), GltfRenderTypes::create);
    }

    private static RenderType create(Key key) {
        RenderType.CompositeState.CompositeStateBuilder builder = RenderType.CompositeState.builder()
                .setTextureState(new TextureStateShard(key.texture(), false, false))
                .setLightmapState(LIGHTMAP)
                .setOverlayState(OVERLAY)
                .setCullState(key.doubleSided() ? NO_CULL : CULL);
        switch (key.alpha()) {
            case OPAQUE -> builder
                    .setShaderState(RENDERTYPE_ENTITY_SOLID_SHADER)
                    .setTransparencyState(NO_TRANSPARENCY);
            case CUTOUT -> builder
                    .setShaderState(key.doubleSided()
                            ? RENDERTYPE_ENTITY_CUTOUT_NO_CULL_SHADER : RENDERTYPE_ENTITY_CUTOUT_SHADER)
                    .setTransparencyState(NO_TRANSPARENCY);
            case TRANSLUCENT -> builder
                    .setShaderState(key.doubleSided()
                            ? RENDERTYPE_ENTITY_TRANSLUCENT_SHADER : RENDERTYPE_ENTITY_TRANSLUCENT_CULL_SHADER)
                    .setTransparencyState(TRANSLUCENT_TRANSPARENCY);
        }
        return RenderType.create("gltf_" + key.alpha().name().toLowerCase(),
                DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.TRIANGLES, 1536,
                false, false, builder.createCompositeState(true));
    }

    private enum Alpha {
        OPAQUE,
        CUTOUT,
        TRANSLUCENT
    }

    private record Key(ResourceLocation texture, Alpha alpha, boolean doubleSided) {
    }
}
