package me.danialisntcool.gltfapi.api.client;

import com.mojang.blaze3d.vertex.PoseStack;
import me.danialisntcool.gltfapi.client.gltf.GltfMaterial;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.resources.ResourceLocation;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.List;

// Tangents are null when the asset has none. Additional UVs start at TEXCOORD_2.
public record GltfMaterialRenderContext(
        ResourceLocation model,
        GltfMaterial material,
        FloatBuffer positions,
        FloatBuffer normals,
        FloatBuffer colors,
        FloatBuffer primaryUvs,
        FloatBuffer secondaryUvs,
        IntBuffer indices,
        PoseStack poseStack,
        MultiBufferSource buffers,
        int packedLight,
        int packedOverlay,
        boolean shaderPack,
        boolean shadowPass,
        FloatBuffer tangents,
        List<FloatBuffer> additionalUvs
) {
    public GltfMaterialRenderContext(ResourceLocation model, GltfMaterial material, FloatBuffer positions,
                                     FloatBuffer normals, FloatBuffer colors, FloatBuffer primaryUvs,
                                     FloatBuffer secondaryUvs, IntBuffer indices, PoseStack poseStack,
                                     MultiBufferSource buffers, int packedLight, int packedOverlay,
                                     boolean shaderPack, boolean shadowPass) {
        this(model, material, positions, normals, colors, primaryUvs, secondaryUvs, indices, poseStack, buffers,
                packedLight, packedOverlay, shaderPack, shadowPass, null, List.of());
    }
    public GltfMaterialRenderContext {
        positions = positions.asReadOnlyBuffer();
        normals = normals.asReadOnlyBuffer();
        colors = colors.asReadOnlyBuffer();
        primaryUvs = primaryUvs.asReadOnlyBuffer();
        secondaryUvs = secondaryUvs.asReadOnlyBuffer();
        indices = indices.asReadOnlyBuffer();
        tangents = tangents == null ? null : tangents.asReadOnlyBuffer();
        additionalUvs = additionalUvs.stream().map(FloatBuffer::asReadOnlyBuffer).toList();
    }
}
