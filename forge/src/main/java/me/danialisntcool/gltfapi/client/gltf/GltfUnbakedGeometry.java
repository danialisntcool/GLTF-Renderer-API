package me.danialisntcool.gltfapi.client.gltf;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.Material;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.ModelState;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.client.RenderTypeGroup;
import net.minecraftforge.client.model.geometry.IGeometryBakingContext;
import net.minecraftforge.client.model.geometry.IUnbakedGeometry;
import net.minecraftforge.client.model.pipeline.QuadBakingVertexConsumer;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

public record GltfUnbakedGeometry(ResourceLocation model, String texture, boolean shade)
        implements IUnbakedGeometry<GltfUnbakedGeometry> {
    @Override
    public BakedModel bake(IGeometryBakingContext context, ModelBaker baker,
                           Function<Material, TextureAtlasSprite> spriteGetter, ModelState modelState,
                           ItemOverrides overrides, ResourceLocation modelLocation) {
        TextureAtlasSprite sprite = spriteGetter.apply(context.hasMaterial(texture) ? context.getMaterial(texture)
                : new GltfModelJson(model, texture, shade).directTexture());
        List<BakedQuad> quads = collect(sprite, shade, output -> GltfBakedGeometry.bake(model,
                context.getRootTransform().compose(modelState.getRotation()).getMatrix(), sprite, output));
        Map<Direction, List<BakedQuad>> culled = new EnumMap<>(Direction.class);
        for (Direction direction : Direction.values()) culled.put(direction, List.of());
        RenderTypeGroup renderTypes = context.getRenderTypeHint() == null
                ? RenderTypeGroup.EMPTY : context.getRenderType(context.getRenderTypeHint());
        return new SimpleBakedModel(quads, culled, context.useAmbientOcclusion(), context.useBlockLight(), context.isGui3d(),
                sprite, context.getTransforms(), overrides, renderTypes);
    }

    static List<BakedQuad> collect(TextureAtlasSprite sprite, boolean shade, Consumer<GltfBakedGeometry.Quads> source) {
        List<BakedQuad> quads = new ArrayList<>();
        QuadBakingVertexConsumer consumer = new QuadBakingVertexConsumer(quads::add);
        consumer.setSprite(sprite);
        consumer.setShade(shade);
        consumer.setHasAmbientOcclusion(true);
        source.accept(new GltfBakedGeometry.Quads() {
            @Override
            public void begin(Direction direction) {
                consumer.setDirection(direction);
            }

            @Override
            public void vertex(float x, float y, float z, int red, int green, int blue, int alpha, float u, float v, float nx, float ny, float nz) {
                consumer.vertex(x, y, z).color(red, green, blue, alpha).uv(u, v).normal(nx, ny, nz).endVertex();
            }

            @Override
            public void end() {
            }
        });
        return quads;
    }
}
