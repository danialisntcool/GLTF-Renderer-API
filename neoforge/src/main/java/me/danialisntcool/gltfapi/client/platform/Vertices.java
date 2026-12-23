package me.danialisntcool.gltfapi.client.platform;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

public final class Vertices {
    private Vertices() {
    }

    public static void entity(VertexConsumer target, float x, float y, float z, float red, float green, float blue, float alpha,
                              float u, float v, int overlay, int light, float nx, float ny, float nz) {
        target.addVertex(x, y, z).setColor(red, green, blue, alpha).setUv(u, v).setOverlay(overlay).setLight(light).setNormal(nx, ny, nz);
    }

    public static void entity(VertexConsumer target, Matrix4f pose, float x, float y, float z, float red, float green, float blue, float alpha,
                              float u, float v, int overlay, int light, float nx, float ny, float nz) {
        target.addVertex(pose, x, y, z).setColor(red, green, blue, alpha).setUv(u, v).setOverlay(overlay).setLight(light).setNormal(nx, ny, nz);
    }

    public static void textured(VertexConsumer target, float x, float y, float z, float u, float v) {
        target.addVertex(x, y, z).setUv(u, v);
    }

    public static void textured(VertexConsumer target, Matrix4f pose, float x, float y, float z, float u, float v) {
        target.addVertex(pose, x, y, z).setUv(u, v);
    }

    public static void line(VertexConsumer target, float x, float y, float z, int color, float nx, float ny, float nz) {
        target.addVertex(x, y, z).setColor(color).setNormal(nx, ny, nz);
    }

    // Whole vertices in the layout of the builder.
    public static void bulk(BufferBuilder target, ByteBuffer data) {
        int bytes = data.remaining(), stride = target.vertexSize;
        if (bytes == 0) return;
        if (bytes % stride != 0) throw new IllegalArgumentException("Vertex data does not match the layout of the buffer");
        target.endLastVertex();
        long address = target.buffer.reserve(bytes);
        MemoryUtil.memCopy(MemoryUtil.memAddress(data), address, bytes);
        target.vertices += bytes / stride;
        target.vertexPointer = address + bytes - stride;
        target.elementsToFill = 0;
    }
}
