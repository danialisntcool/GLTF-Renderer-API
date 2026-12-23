package me.danialisntcool.gltfapi.client.render;

import com.google.common.collect.ImmutableMap;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;

public final class GltfVertexFormats {
    private static final VertexFormatElement UV1 = new VertexFormatElement(
            1, VertexFormatElement.Type.FLOAT, VertexFormatElement.Usage.UV, 2);
    public static final VertexFormatElement MATERIAL_UV1 = new VertexFormatElement(
            3, VertexFormatElement.Type.FLOAT, VertexFormatElement.Usage.UV, 2);
    private static final VertexFormatElement JOINTS = new VertexFormatElement(
            2, VertexFormatElement.Type.FLOAT, VertexFormatElement.Usage.UV, 4);
    private static final VertexFormatElement WEIGHTS = new VertexFormatElement(
            3, VertexFormatElement.Type.FLOAT, VertexFormatElement.Usage.UV, 4);

    public static final VertexFormat MODEL = new VertexFormat(ImmutableMap.<String, VertexFormatElement>builder()
            .put("Position", DefaultVertexFormat.ELEMENT_POSITION)
            .put("UV0", DefaultVertexFormat.ELEMENT_UV0)
            .put("UV1", UV1)
            .put("Color", DefaultVertexFormat.ELEMENT_COLOR)
            .put("Normal", DefaultVertexFormat.ELEMENT_NORMAL)
            .put("Padding", DefaultVertexFormat.ELEMENT_PADDING)
            .build());

    public static final VertexFormat BUFFERED_PBR = new VertexFormat(ImmutableMap.<String, VertexFormatElement>builder()
            .put("Position", DefaultVertexFormat.ELEMENT_POSITION)
            .put("Color", DefaultVertexFormat.ELEMENT_COLOR)
            .put("UV0", DefaultVertexFormat.ELEMENT_UV0)
            .put("UV1", DefaultVertexFormat.ELEMENT_UV1)
            .put("UV2", DefaultVertexFormat.ELEMENT_UV2)
            .put("Normal", DefaultVertexFormat.ELEMENT_NORMAL)
            .put("Padding", DefaultVertexFormat.ELEMENT_PADDING)
            .put("MaterialUV1", MATERIAL_UV1)
            .build());

    static final VertexFormatElement TANGENT = new VertexFormatElement(
            0, VertexFormatElement.Type.SHORT, VertexFormatElement.Usage.NORMAL, 4);
    private static final VertexFormatElement ADDITIONAL_UV = new VertexFormatElement(
            4, VertexFormatElement.Type.FLOAT, VertexFormatElement.Usage.UV, 4);
    private static final VertexFormatElement MATERIAL_SCALE = new VertexFormatElement(
            0, VertexFormatElement.Type.FLOAT, VertexFormatElement.Usage.GENERIC, 1);

    public static final VertexFormat BUFFERED_EXTENDED = new VertexFormat(ImmutableMap.<String, VertexFormatElement>builder()
            .put("Position", DefaultVertexFormat.ELEMENT_POSITION)
            .put("Color", DefaultVertexFormat.ELEMENT_COLOR)
            .put("UV0", DefaultVertexFormat.ELEMENT_UV0)
            .put("UV1", DefaultVertexFormat.ELEMENT_UV1)
            .put("UV2", DefaultVertexFormat.ELEMENT_UV2)
            .put("Normal", DefaultVertexFormat.ELEMENT_NORMAL)
            .put("Padding", DefaultVertexFormat.ELEMENT_PADDING)
            .put("MaterialUV1", MATERIAL_UV1)
            .put("Tangent", TANGENT)
            .put("AdditionalUv", ADDITIONAL_UV)
            .put("MaterialScale", MATERIAL_SCALE)
            .build());

    // Tangents and extra UVs live in a separate buffer. This layout only fixes their attribute locations.
    public static final VertexFormat EXTENDED_MODEL = new VertexFormat(ImmutableMap.<String, VertexFormatElement>builder()
            .put("Position", DefaultVertexFormat.ELEMENT_POSITION)
            .put("UV0", DefaultVertexFormat.ELEMENT_UV0)
            .put("UV1", UV1)
            .put("Color", DefaultVertexFormat.ELEMENT_COLOR)
            .put("Normal", DefaultVertexFormat.ELEMENT_NORMAL)
            .put("Padding", DefaultVertexFormat.ELEMENT_PADDING)
            .put("Joints", JOINTS)
            .put("Weights", WEIGHTS)
            .put("Tangent", TANGENT)
            .put("AdditionalUv", ADDITIONAL_UV)
            .build());

    public static final VertexFormat SKINNED_MODEL = new VertexFormat(ImmutableMap.<String, VertexFormatElement>builder()
            .put("Position", DefaultVertexFormat.ELEMENT_POSITION)
            .put("UV0", DefaultVertexFormat.ELEMENT_UV0)
            .put("UV1", UV1)
            .put("Color", DefaultVertexFormat.ELEMENT_COLOR)
            .put("Normal", DefaultVertexFormat.ELEMENT_NORMAL)
            .put("Padding", DefaultVertexFormat.ELEMENT_PADDING)
            .put("Joints", JOINTS)
            .put("Weights", WEIGHTS)
            .build());

    private GltfVertexFormats() {
    }
}
