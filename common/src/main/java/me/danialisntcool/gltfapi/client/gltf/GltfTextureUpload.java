package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import java.io.IOException;
import java.nio.ByteBuffer;

/** Staging texture. The caller keeps the decoded pixels alive until the final row is submitted. */
final class GltfTextureUpload implements AutoCloseable {
    private static final int TARGET = GL11.GL_TEXTURE_2D;
    private final GltfTextureDecoder.Decoded data;
    private final GltfSampler sampler;
    private GltfUploadedTexture texture;
    private int level;
    private int row;
    private boolean complete;
    private long allocatedBytes;

    long allocatedBytes() {
        return allocatedBytes;
    }

    GltfTextureUpload(GltfTextureDecoder.Decoded data, GltfSampler sampler) {
        this.data = data;
        this.sampler = sampler;
    }

    boolean complete() {
        return complete;
    }

    long step(long budget) throws IOException {
        RenderSystem.assertOnRenderThreadOrInit();
        if (complete || budget <= 0) return 0;
        int binding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int alignment = GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT);
        int rowLength = GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH);
        int skipRows = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS);
        int skipPixels = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS);
        int pbo = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        try {
            if (pbo != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            unpack(4, 0, 0, 0);
            return submit(budget);
        } finally {
            unpack(alignment, rowLength, skipRows, skipPixels);
            if (pbo != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, pbo);
            GlStateManager._bindTexture(binding);
            GL11.glBindTexture(TARGET, binding);
        }
    }

    private static void unpack(int alignment, int length, int rows, int pixels) {
        GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, alignment);
        GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, length);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, rows);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, pixels);
    }

    private long submit(long budget) throws IOException {
        var layout = data.layout();
        int drop = data.drop();
        int last = layout.levelCount(drop, sampler) - 1;
        if (texture == null) texture = new GltfUploadedTexture(data.srgb(), last > 0, sampler);
        GL11.glBindTexture(TARGET, texture.getId());
        int block = layout.blockBytes(drop);
        long sent = 0;
        while (level < data.pixels().length) {
            int w = layout.width(drop + level), h = layout.height(drop + level);
            int unit = block == 0 ? 1 : 4;
            int stride = block == 0 ? w * 4 : ((w + 3) / 4) * block;
            int count = (int) Math.min((h - row + unit - 1) / unit, (budget - sent) / stride);
            if (count == 0) break;
            ByteBuffer source = data.pixels()[level];
            int height = Math.min(h - row, count * unit);
            boolean whole = row == 0 && height == h;
            if (row == 0) {
                if (block == 0) {
                    GL11.glTexImage2D(TARGET, level, data.format(), w, h, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE,
                            whole ? source : null);
                } else if (whole) {
                    GL13.glCompressedTexImage2D(TARGET, level, data.format(), w, h, 0, source);
                } else {
                    GL13.glCompressedTexImage2D(TARGET, level, data.format(), w, h, 0, source.remaining(), 0L);
                }
                if (GL11.glGetTexLevelParameteri(TARGET, level, GL11.GL_TEXTURE_WIDTH) != w) {
                    throw new IOException("GPU rejected glTF texture level " + level);
                }
                allocatedBytes += GltfTextureLayout.levelBytes(w, h, block);
            }
            if (!whole) {
                ByteBuffer slice = source.slice(row / unit * stride, count * stride);
                if (block == 0) GL11.glTexSubImage2D(TARGET, level, 0, row, w, height,
                        GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, slice);
                else GL13.glCompressedTexSubImage2D(TARGET, level, 0, row, w, height, data.format(), slice);
            }
            sent += (long) count * stride;
            row += height;
            if (row == h) {
                level++;
                row = 0;
            }
        }
        if (level == data.pixels().length) {
            GL11.glTexParameteri(TARGET, GL12.GL_TEXTURE_MAX_LEVEL, last);
            GL11.glTexParameteri(TARGET, GL12.GL_TEXTURE_MAX_LOD, last);
            if (layout.generate(drop) && last > 0) GL30.glGenerateMipmap(TARGET);
            sampler.apply(last > 0);
            complete = true;
        }
        return sent;
    }

    GltfUploadedTexture finish() {
        if (!complete || texture == null) throw new IllegalStateException("Incomplete texture upload");
        var result = texture;
        texture = null;
        return result;
    }

    @Override
    public void close() {
        if (texture != null) texture.close();
        texture = null;
    }
}
