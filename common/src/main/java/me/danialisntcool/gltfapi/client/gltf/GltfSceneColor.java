package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;
import org.slf4j.Logger;

final class GltfSceneColor {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long IDLE_NANOS = 10_000_000_000L;
    private static final int MAX_LEVELS = 9;
    private static final int COPIES_PER_STAGE = 8;

    record Region(int left, int bottom, int right, int top) {
        boolean covers(Region other) {
            return left <= other.left && bottom <= other.bottom && right >= other.right && top >= other.top;
        }

        boolean isEmpty() {
            return right <= left || top <= bottom;
        }
    }

    private static final class Copy {
        final int width, height, shift;
        int texture;
        int[] framebuffers = {};
        long lastUse;

        Copy(int width, int height, int shift) {
            this.width = width;
            this.height = height;
            this.shift = shift;
        }

        long bytes() {
            long bytes = 0;
            for (int level = 0; level < framebuffers.length; level++) {
                bytes += 4L * Math.max(1, width >> level) * Math.max(1, height >> level);
            }
            return bytes;
        }

        void delete() {
            for (int framebuffer : framebuffers) if (framebuffer != 0) GL30.glDeleteFramebuffers(framebuffer);
            if (texture != 0) GlStateManager._deleteTexture(texture);
        }
    }

    private static final Copy[] COPIES = new Copy[2];
    private static Copy copy;
    private static boolean unavailable;
    private static final int[] capturedViewport = new int[4];
    private static Region captured;
    private static int capturedLevels;
    private static int capturedTarget;
    private static int captures;
    private static long totalCaptures;
    private static final int[] viewport = new int[4];

    private GltfSceneColor() {
    }

    static boolean available() {
        return !unavailable && GltfClientConfig.TRANSMISSION_QUALITY.get() != GltfClientConfig.TransmissionQuality.BLENDED;
    }

    static int texture() {
        return copy == null ? 0 : copy.texture;
    }

    static int[] viewport() {
        return viewport;
    }

    static int maxLod() {
        return Math.max(0, capturedLevels - 1);
    }

    static long totalCaptures() {
        return totalCaptures;
    }

    static long storageBytes() {
        long bytes = 0;
        for (Copy item : COPIES) if (item != null) bytes += item.bytes();
        return bytes;
    }

    static void invalidate() {
        captured = null;
        captures = 0;
    }

    // A new copy lets a model see its own opaque parts, up to a fixed count per stage.
    static void refresh() {
        if (captures < COPIES_PER_STAGE) captured = null;
    }

    static Region captured() {
        return captured;
    }

    static int[] readViewport() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var values = stack.mallocInt(4);
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, values);
            values.get(viewport);
        }
        return viewport;
    }

    static Region fullRegion() {
        return new Region(0, 0, viewport[2], viewport[3]);
    }

    static boolean capture(Region wanted, float lod) {
        RenderSystem.assertOnRenderThread();
        if (!available()) return false;
        int target = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        readViewport();
        boolean moved = !java.util.Arrays.equals(viewport, capturedViewport);
        int needed = levels(lod);
        if (copy != null) copy.lastUse = System.nanoTime();
        if (viewport[2] <= 0 || viewport[3] <= 0) return false;
        if (!moved && captured != null && target == capturedTarget && captured.covers(wanted) && capturedLevels >= needed) return true;
        if (captures >= COPIES_PER_STAGE) {
            wanted = fullRegion();
            needed = MAX_LEVELS;
        }
        if (wanted.isEmpty()) return false;
        try {
            return copy(target, wanted, needed);
        } catch (RuntimeException | LinkageError failure) {
            fail(failure);
            return false;
        }
    }

    static int levels(float lod) {
        return Math.min(MAX_LEVELS, 1 + (int) Math.ceil(Math.max(0, lod)));
    }

    private static boolean copy(int target, Region region, int levels) {
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        boolean srgb = GL11.glIsEnabled(GL30.GL_FRAMEBUFFER_SRGB);
        try {
            if (GL11.glGetInteger(GL13.GL_SAMPLES) > 0) return false;
            int wantedShift = GltfClientConfig.TRANSMISSION_QUALITY.get() == GltfClientConfig.TransmissionQuality.HALF ? 1 : 0;
            allocate(Math.max(1, viewport[2] >> wantedShift), Math.max(1, viewport[3] >> wantedShift), wantedShift);
            int[] framebuffers = copy.framebuffers;
            int width = copy.width, height = copy.height, shift = copy.shift;
            levels = Math.min(levels, framebuffers.length);
            if (scissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
            if (srgb) GL11.glDisable(GL30.GL_FRAMEBUFFER_SRGB);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffers[0]);
            int left = region.left >> shift, bottom = region.bottom >> shift;
            int right = Math.min(width, ceilShift(region.right, shift)), top = Math.min(height, ceilShift(region.top, shift));
            GL30.glBlitFramebuffer(viewport[0] + (left << shift), viewport[1] + (bottom << shift),
                    viewport[0] + (right << shift), viewport[1] + (top << shift), left, bottom, right, top,
                    GL11.GL_COLOR_BUFFER_BIT, shift == 0 ? GL11.GL_NEAREST : GL11.GL_LINEAR);
            for (int level = 1; level < levels; level++) {
                left >>= 1;
                bottom >>= 1;
                right = Math.min(Math.max(1, width >> level), right + 1 >> 1);
                top = Math.min(Math.max(1, height >> level), top + 1 >> 1);
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, framebuffers[level - 1]);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffers[level]);
                GL30.glBlitFramebuffer(left * 2, bottom * 2, Math.min(right * 2, Math.max(1, width >> level - 1)),
                        Math.min(top * 2, Math.max(1, height >> level - 1)), left, bottom, right, top,
                        GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);
            }
            captured = region;
            capturedLevels = levels;
            capturedTarget = target;
            System.arraycopy(viewport, 0, capturedViewport, 0, 4);
            captures++;
            totalCaptures++;
            return true;
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target);
            if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
            if (srgb) GL11.glEnable(GL30.GL_FRAMEBUFFER_SRGB);
        }
    }

    private static int ceilShift(int value, int amount) {
        return value + (1 << amount) - 1 >> amount;
    }

    private static void allocate(int newWidth, int newHeight, int newShift) {
        int slot = 0;
        for (int index = 0; index < COPIES.length; index++) {
            Copy known = COPIES[index];
            if (known != null && known.width == newWidth && known.height == newHeight && known.shift == newShift) {
                copy = known;
                copy.lastUse = System.nanoTime();
                return;
            }
            if (known == null || COPIES[slot] != null && known.lastUse < COPIES[slot].lastUse) slot = index;
        }
        captured = null;
        if (COPIES[slot] != null) COPIES[slot].delete();
        Copy created = copy = COPIES[slot] = new Copy(newWidth, newHeight, newShift);
        created.lastUse = System.nanoTime();
        int binding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int unpack = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        int width = newWidth, height = newHeight;
        int levels = Math.min(MAX_LEVELS, 32 - Integer.numberOfLeadingZeros(Math.max(newWidth, newHeight)));
        int texture = created.texture = GL11.glGenTextures();
        int[] framebuffers = created.framebuffers = new int[levels];
        boolean complete = false;
        try {
            if (unpack != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, levels - 1);
            for (int level = 0; level < levels; level++) {
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, level, GL11.GL_RGBA8, Math.max(1, width >> level),
                        Math.max(1, height >> level), 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (java.nio.ByteBuffer) null);
            }
            for (int level = 0; level < levels; level++) {
                framebuffers[level] = GL30.glGenFramebuffers();
                GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffers[level]);
                GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, level);
                if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
                    throw new IllegalStateException("Scene color framebuffer is incomplete");
                }
            }
            complete = true;
        } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, binding);
            if (unpack != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpack);
            if (!complete) release();
        }
    }

    private static void fail(Throwable failure) {
        unavailable = true;
        release();
        LOGGER.warn("Scene color is unavailable, so transmissive materials use blending until the next resource reload", failure);
    }

    static void trim(long now) {
        invalidate();
        for (int index = 0; index < COPIES.length; index++) {
            if (COPIES[index] != null && now - COPIES[index].lastUse > IDLE_NANOS) release(index);
        }
    }

    private static void release(int index) {
        if (COPIES[index] == null) return;
        COPIES[index].delete();
        if (copy == COPIES[index]) copy = null;
        COPIES[index] = null;
    }

    private static void release() {
        invalidate();
        for (int index = 0; index < COPIES.length; index++) release(index);
    }

    static void clear() {
        release();
        unavailable = false;
    }
}
