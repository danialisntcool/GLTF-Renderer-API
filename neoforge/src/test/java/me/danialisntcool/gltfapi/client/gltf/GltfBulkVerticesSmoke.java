package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import me.danialisntcool.gltfapi.client.platform.MeshWriter;
import me.danialisntcool.gltfapi.client.platform.Vertices;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

final class GltfBulkVerticesSmoke {
    private GltfBulkVerticesSmoke() {
    }

    static void verify() {
        MeshWriter writer = new MeshWriter(64), copy = new MeshWriter(64);
        for (int round = 0; round < 3; round++) {
            var expected = writer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
            for (int index = 0; index < 600; index++) vertex(expected, index);
            var whole = writer.end();
            var mixed = copy.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
            int stride = DefaultVertexFormat.NEW_ENTITY.getVertexSize();
            for (int index = 0; index < 3; index++) vertex(mixed, index);
            Vertices.bulk(mixed, whole.vertices().slice(3 * stride, 594 * stride));
            for (int index = 597; index < 600; index++) vertex(mixed, index);
            var result = copy.end();
            ByteBuffer first = whole.vertices(), second = result.vertices();
            if (result.data().drawState().vertexCount() != 600 || first.remaining() != second.remaining() || first.mismatch(second) != -1)
                throw new IllegalStateException("Bulk vertices differ from single vertices in round " + round);
            whole.release();
            result.release();
        }
        ByteBuffer odd = MemoryUtil.memAlloc(35);
        try {
            var target = writer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
            boolean refused = false;
            try {
                Vertices.bulk(target, odd);
            } catch (IllegalArgumentException expected) {
                refused = true;
            }
            if (!refused) throw new IllegalStateException("Data of another vertex layout was accepted");
            writer.cancel();
        } finally {
            MemoryUtil.memFree(odd);
        }
        // Vertices of a cancelled mesh must not end up in front of the next one.
        var broken = writer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
        for (int index = 100; index < 103; index++) vertex(broken, index);
        writer.cancel();
        var next = writer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
        for (int index = 1; index < 4; index++) vertex(next, index);
        var clean = writer.end();
        if (clean.vertices().remaining() != 3 * DefaultVertexFormat.NEW_ENTITY.getVertexSize() || clean.vertices().getFloat(0) != 1)
            throw new IllegalStateException("A cancelled mesh left vertices behind");
        clean.release();
        System.out.println("Bulk vertices match single vertices, also between them");
    }

    private static void vertex(com.mojang.blaze3d.vertex.BufferBuilder target, int index) {
        Vertices.entity(target, index, index * 0.5F, -index, index % 7 / 7F, 0.5F, 1, 1, index % 3, index % 5, index, 240 << 16 | index % 200, 0, 1, 0);
    }
}
