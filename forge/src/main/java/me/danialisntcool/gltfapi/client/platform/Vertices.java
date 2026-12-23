package me.danialisntcool.gltfapi.client.platform;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Matrix4f;

import java.nio.ByteBuffer;

public final class Vertices {
    private Vertices() {
    }

    public static void entity(VertexConsumer target, float x, float y, float z, float red, float green, float blue, float alpha,
                              float u, float v, int overlay, int light, float nx, float ny, float nz) {
        target.vertex(x, y, z).color(red, green, blue, alpha).uv(u, v).overlayCoords(overlay).uv2(light).normal(nx, ny, nz).endVertex();
    }

    public static void entity(VertexConsumer target, Matrix4f pose, float x, float y, float z, float red, float green, float blue, float alpha,
                              float u, float v, int overlay, int light, float nx, float ny, float nz) {
        target.vertex(pose, x, y, z).color(red, green, blue, alpha).uv(u, v).overlayCoords(overlay).uv2(light).normal(nx, ny, nz).endVertex();
    }

    public static void textured(VertexConsumer target, float x, float y, float z, float u, float v) {
        target.vertex(x, y, z).uv(u, v).endVertex();
    }

    public static void textured(VertexConsumer target, Matrix4f pose, float x, float y, float z, float u, float v) {
        target.vertex(pose, x, y, z).uv(u, v).endVertex();
    }

    public static void line(VertexConsumer target, float x, float y, float z, int color, float nx, float ny, float nz) {
        target.vertex(x, y, z).color(color).normal(nx, ny, nz).endVertex();
    }

    // Whole vertices in the layout of the builder.
    public static void bulk(BufferBuilder target, ByteBuffer data) {
        target.putBulkData(data);
    }
}
