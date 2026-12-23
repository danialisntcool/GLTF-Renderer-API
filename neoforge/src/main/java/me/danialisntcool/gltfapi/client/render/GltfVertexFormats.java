package me.danialisntcool.gltfapi.client.render;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;

public final class GltfVertexFormats {
    private static final VertexFormatElement UV1 = floats(1, 2);
    public static final VertexFormatElement MATERIAL_UV1 = floats(3, 2);
    private static final VertexFormatElement JOINTS = floats(2, 4);
    private static final VertexFormatElement WEIGHTS = floats(3, 4);
    static final VertexFormatElement TANGENT = VertexFormatElement.register(VertexFormatElement.findNextId(), 0,
            VertexFormatElement.Type.SHORT, VertexFormatElement.Usage.NORMAL, 4);
    private static final VertexFormatElement ADDITIONAL_UV = floats(4, 4);
    private static final VertexFormatElement MATERIAL_SCALE = VertexFormatElement.register(VertexFormatElement.findNextId(), 0,
            VertexFormatElement.Type.FLOAT, VertexFormatElement.Usage.GENERIC, 1);

    public static final VertexFormat MODEL = VertexFormat.builder()
            .add("Position", VertexFormatElement.POSITION)
            .add("UV0", VertexFormatElement.UV0)
            .add("UV1", UV1)
            .add("Color", VertexFormatElement.COLOR)
            .add("Normal", VertexFormatElement.NORMAL)
            .padding(1)
            .build();

    public static final VertexFormat BUFFERED_PBR = VertexFormat.builder()
            .add("Position", VertexFormatElement.POSITION)
            .add("Color", VertexFormatElement.COLOR)
            .add("UV0", VertexFormatElement.UV0)
            .add("UV1", VertexFormatElement.UV1)
            .add("UV2", VertexFormatElement.UV2)
            .add("Normal", VertexFormatElement.NORMAL)
            .padding(1)
            .add("MaterialUV1", MATERIAL_UV1)
            .build();

    public static final VertexFormat BUFFERED_EXTENDED = VertexFormat.builder()
            .add("Position", VertexFormatElement.POSITION)
            .add("Color", VertexFormatElement.COLOR)
            .add("UV0", VertexFormatElement.UV0)
            .add("UV1", VertexFormatElement.UV1)
            .add("UV2", VertexFormatElement.UV2)
            .add("Normal", VertexFormatElement.NORMAL)
            .padding(1)
            .add("MaterialUV1", MATERIAL_UV1)
            .add("Tangent", TANGENT)
            .add("AdditionalUv", ADDITIONAL_UV)
            .add("MaterialScale", MATERIAL_SCALE)
            .build();

    // Tangents and extra UVs live in a separate buffer. This layout only fixes their attribute locations.
    public static final VertexFormat EXTENDED_MODEL = VertexFormat.builder()
            .add("Position", VertexFormatElement.POSITION)
            .add("UV0", VertexFormatElement.UV0)
            .add("UV1", UV1)
            .add("Color", VertexFormatElement.COLOR)
            .add("Normal", VertexFormatElement.NORMAL)
            .padding(1)
            .add("Joints", JOINTS)
            .add("Weights", WEIGHTS)
            .add("Tangent", TANGENT)
            .add("AdditionalUv", ADDITIONAL_UV)
            .build();

    public static final VertexFormat SKINNED_MODEL = VertexFormat.builder()
            .add("Position", VertexFormatElement.POSITION)
            .add("UV0", VertexFormatElement.UV0)
            .add("UV1", UV1)
            .add("Color", VertexFormatElement.COLOR)
            .add("Normal", VertexFormatElement.NORMAL)
            .padding(1)
            .add("Joints", JOINTS)
            .add("Weights", WEIGHTS)
            .build();

    private static VertexFormatElement floats(int index, int count) {
        return VertexFormatElement.register(VertexFormatElement.findNextId(), index, VertexFormatElement.Type.FLOAT,
                VertexFormatElement.Usage.UV, count);
    }

    private GltfVertexFormats() {
    }
}
