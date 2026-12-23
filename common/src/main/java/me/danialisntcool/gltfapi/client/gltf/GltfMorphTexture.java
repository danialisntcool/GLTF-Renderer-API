package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.GlStateManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;

final class GltfMorphTexture {
    private GltfMorphTexture() {}

    static int upload(GltfPrimitive primitive) {
        int targets = primitive.morphTargetCount();
        int stride = primitive.morphStride();
        int texels = Math.multiplyExact(primitive.positions().length / 3, targets * stride);
        int max = GL11.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE);
        if (texels == 0 || (long) max * max < texels) return 0;
        int width = Math.min(max, Math.min(texels, Math.max(1024, (texels + max - 1) / max)));
        int rows = (texels + width - 1) / width;
        int block = Math.min(rows, Math.max(1, 65536 / width));
        int target = GL11.GL_TEXTURE_2D;
        int binding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int pbo = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        int align = GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT);
        int length = GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH);
        int skip = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS);
        int pixels = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS);
        int swap = GL11.glGetInteger(GL11.GL_UNPACK_SWAP_BYTES);
        FloatBuffer data = MemoryUtil.memAllocFloat(width * block * 3);
        int texture = GL11.glGenTextures();
        boolean complete = false;
        try {
            if (pbo != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            unpack(4, 0, 0, 0, 0);
            GL11.glBindTexture(target, texture);
            GL11.glTexParameteri(target, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(target, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(target, GL12.GL_TEXTURE_MAX_LEVEL, 0);
            GL11.glTexImage2D(target, 0, GL30.GL_RGB32F, width, rows, 0, GL11.GL_RGB, GL11.GL_FLOAT, (FloatBuffer) null);
            if (GL11.glGetTexLevelParameteri(target, 0, GL11.GL_TEXTURE_WIDTH) != width) return 0;
            for (int y = 0; y < rows; y += block) {
                int count = Math.min(block, rows - y);
                data.clear();
                int end = Math.min(texels, (y + count) * width);
                for (int i = y * width; i < end; i++) {
                    int index = (i / stride) % targets;
                    int vertex = (i / stride) / targets;
                    float[] source = switch (i % stride) {
                        case 0 -> primitive.morphPositions()[index];
                        case 1 -> primitive.morphNormals()[index];
                        default -> primitive.morphTangents()[index];
                    };
                    data.put(source, vertex * 3, 3);
                }
                while (data.position() < count * width * 3) data.put(0);
                GL11.glTexSubImage2D(target, 0, 0, y, width, count, GL11.GL_RGB, GL11.GL_FLOAT, data.flip());
            }
            complete = true;
            return texture;
        } finally {
            MemoryUtil.memFree(data);
            unpack(align, length, skip, pixels, swap);
            if (pbo != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, pbo);
            GL11.glBindTexture(target, binding);
            if (!complete) GlStateManager._deleteTexture(texture);
        }
    }

    private static void unpack(int align, int length, int skip, int pixels, int swap) {
        GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, align);
        GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, length);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, skip);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, pixels);
        GL11.glPixelStorei(GL11.GL_UNPACK_SWAP_BYTES, swap);
    }
}
