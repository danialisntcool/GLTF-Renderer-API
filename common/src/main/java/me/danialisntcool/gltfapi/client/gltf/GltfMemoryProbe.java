package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.ATIMeminfo;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.NVXGPUMemoryInfo;

import java.lang.management.ManagementFactory;
import java.util.Locale;
import java.util.function.LongSupplier;

/** The active GL context identifies the rendering GPU even on dual-adapter machines. */
record GltfMemoryProbe(String source, long ceiling, long reserve, int divisor, LongSupplier freeBytes) {
    static final long MIB = 1024L * 1024;
    static final long UNKNOWN = -1;

    static GltfMemoryProbe detect() {
        RenderSystem.assertOnRenderThreadOrInit();
        var caps = GL.getCapabilities();
        boolean shared = likelyShared(GL11.glGetString(GL11.GL_RENDERER));
        if (caps.GL_NVX_gpu_memory_info) {
            long total = kib(GL11.glGetInteger(NVXGPUMemoryInfo.GL_GPU_MEMORY_INFO_DEDICATED_VIDMEM_NVX));
            if (total > 0) {
                return dedicated(total, () -> kib(GL11.glGetInteger(
                        NVXGPUMemoryInfo.GL_GPU_MEMORY_INFO_CURRENT_AVAILABLE_VIDMEM_NVX)));
            }
        }
        if (caps.GL_ATI_meminfo) {
            int[] pools = new int[4];
            return texturePool(shared, () -> {
                pools[0] = -1;
                GL11.glGetIntegerv(ATIMeminfo.GL_TEXTURE_FREE_MEMORY_ATI, pools);
                return kib(pools[0]);
            });
        }
        if (shared) {
            try {
                if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
                    long total = os.getTotalMemorySize();
                    if (total > 0) return systemMemory(total, os::getFreeMemorySize);
                }
            } catch (RuntimeException | LinkageError unavailable) {
                // Some trimmed Java runtimes omit jdk.management.
            }
        }
        return fallback(shared);
    }

    static boolean likelyShared(String renderer) {
        if (renderer == null) return false;
        String name = renderer.toLowerCase(Locale.ROOT);
        return name.contains("intel") && (name.contains("hd graphics") || name.contains("iris")
                || name.contains("uhd") || name.contains("graphics") && !name.contains("arc"))
                || name.contains("apple m") || name.contains("radeon(tm) graphics")
                || name.contains("radeon graphics") || name.matches(".*radeon(?:\\(tm\\))? [0-9]{3,4}m(?: |$).*");
    }

    static long kib(int value) {
        return value < 0 ? UNKNOWN : value * 1024L;
    }

    static GltfMemoryProbe dedicated(long total, LongSupplier available) {
        long cap = Math.max(16 * MIB, Math.min(total / 8, 2048 * MIB));
        long reserve = Math.min(total / 16, 512 * MIB);
        return new GltfMemoryProbe("NVX dedicated GPU memory", cap, reserve, 3, () -> {
            long free = available.getAsLong();
            return free > total ? UNKNOWN : free;
        });
    }

    static GltfMemoryProbe texturePool(boolean shared, LongSupplier available) {
        return new GltfMemoryProbe("ATI texture pool", (shared ? 128 : 1024) * MIB, 128 * MIB, 6, available);
    }

    static GltfMemoryProbe systemMemory(long total, LongSupplier available) {
        long cap = Math.max(32 * MIB, Math.min(total / 128, 128 * MIB));
        return new GltfMemoryProbe("shared graphics, system RAM estimate", cap,
                Math.min(total / 8, 1024 * MIB), 12, () -> {
                    long free = available.getAsLong();
                    return free > total ? UNKNOWN : free;
                });
    }

    static GltfMemoryProbe fallback(boolean shared) {
        return new GltfMemoryProbe("no GPU memory reading", (shared ? 64 : 128) * MIB, 0, 1, null);
    }

    long target(long allocated) {
        if (freeBytes == null) return ceiling;
        long free;
        try {
            free = freeBytes.getAsLong();
        } catch (RuntimeException | LinkageError unavailable) {
            return UNKNOWN;
        }
        if (free < 0 || free > Long.MAX_VALUE - allocated) return UNKNOWN;
        // Reconstruct headroom before this renderer's allocations to avoid chasing our own uploads.
        long usable = Math.max(0, free + allocated - reserve);
        return Math.min(ceiling, usable / divisor) / MIB * MIB;
    }
}
