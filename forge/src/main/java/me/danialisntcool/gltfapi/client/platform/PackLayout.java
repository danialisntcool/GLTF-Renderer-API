package me.danialisntcool.gltfapi.client.platform;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;

// The entity layout that Oculus writes for shader packs, 56 bytes per vertex.
public final class PackLayout {
    public static final int STRIDE = 56;

    private PackLayout() {
    }

    public static boolean matches(VertexFormat format) {
        if (format.getVertexSize() != STRIDE) return false;
        var elements = format.getElements();
        var standard = DefaultVertexFormat.NEW_ENTITY.getElements();
        if (elements.size() != standard.size() + 4 || !elements.subList(0, standard.size()).equals(standard)) return false;
        return attribute(format, "iris_Entity", 36, VertexFormatElement.Type.USHORT, 3)
                && attribute(format, "mc_midTexCoord", 42, VertexFormatElement.Type.FLOAT, 2)
                && attribute(format, "at_tangent", 50, VertexFormatElement.Type.BYTE, 4)
                && attribute(format, "Padding2", 54, VertexFormatElement.Type.SHORT, 1);
    }

    private static boolean attribute(VertexFormat format, String name, int offset, VertexFormatElement.Type type, int count) {
        int index = format.getElementAttributeNames().indexOf(name);
        if (index < 0 || format.getOffset(index) != offset) return false;
        VertexFormatElement element = format.getElements().get(index);
        return element.getType() == type && element.getCount() == count;
    }
}
