package me.danialisntcool.gltfapi.client.platform;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.VertexFormat;

import java.nio.ByteBuffer;

public final class MeshWriter {
    private final BufferBuilder builder;

    public MeshWriter(int bytes) {
        builder = new BufferBuilder(bytes);
    }

    public BufferBuilder begin(VertexFormat.Mode mode, VertexFormat format) {
        builder.begin(mode, format);
        return builder;
    }

    public Mesh end() {
        return new Mesh(builder.end());
    }

    public void cancel() {
        if (builder.building()) builder.end().release();
    }

    public record Mesh(BufferBuilder.RenderedBuffer data) {
        public boolean isEmpty() {
            return data.isEmpty();
        }

        public ByteBuffer vertices() {
            return data.vertexBuffer();
        }

        public VertexFormat format() {
            return data.drawState().format();
        }

        // Also releases the mesh.
        public void draw() {
            BufferUploader.drawWithShader(data);
        }

        public void release() {
            data.release();
        }
    }
}
