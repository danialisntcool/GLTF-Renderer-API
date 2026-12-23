package me.danialisntcool.gltfapi.client.platform;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;

public final class PackLayout {
    public static final int STRIDE = 56;
    public static final boolean WRITES_BULK = false;

    private PackLayout() {
    }

    public static boolean matches(VertexFormat format) {
        if (format.getVertexSize() != STRIDE) return false;
        for (VertexFormatElement element : DefaultVertexFormat.NEW_ENTITY.getElements()) {
            if (!format.contains(element) || format.getOffset(element) != DefaultVertexFormat.NEW_ENTITY.getOffset(element)) return false;
        }
        return attribute(format, "iris_Entity", 36, VertexFormatElement.Type.USHORT, 3)
                && attribute(format, "mc_midTexCoord", 42, VertexFormatElement.Type.FLOAT, 2)
                && attribute(format, "at_tangent", 50, VertexFormatElement.Type.BYTE, 4);
    }

    private static boolean attribute(VertexFormat format, String name, int offset, VertexFormatElement.Type type, int count) {
        for (VertexFormatElement element : format.getElements()) {
            if (format.getElementName(element).equals(name)) {
                return format.getOffset(element) == offset && element.type() == type && element.count() == count;
            }
        }
        return false;
    }
}
