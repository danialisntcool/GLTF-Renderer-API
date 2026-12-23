package me.danialisntcool.gltfapi.client.platform;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;

import java.nio.ByteBuffer;

public final class MeshWriter {
    private final ByteBufferBuilder bytes;
    private BufferBuilder builder;

    public MeshWriter(int bytes) {
        this.bytes = new ByteBufferBuilder(bytes);
    }

    public BufferBuilder begin(VertexFormat.Mode mode, VertexFormat format) {
        if (builder != null) throw new IllegalStateException("The last mesh was not finished");
        return builder = new BufferBuilder(bytes, mode, format);
    }

    public Mesh end() {
        BufferBuilder finished = builder;
        builder = null;
        return new Mesh(finished.build());
    }

    public void cancel() {
        if (builder == null) return;
        builder = null;
        ScratchBuffers.discard(bytes);
    }

    public record Mesh(MeshData data) {
        public boolean isEmpty() {
            return data == null;
        }

        public ByteBuffer vertices() {
            return data.vertexBuffer();
        }

        public VertexFormat format() {
            return data.drawState().format();
        }

        // Also releases the mesh.
        public void draw() {
            if (data != null) BufferUploader.drawWithShader(data);
        }

        public void release() {
            if (data != null) data.close();
        }
    }
}
