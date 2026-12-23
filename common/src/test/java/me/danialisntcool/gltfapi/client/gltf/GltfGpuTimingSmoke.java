package me.danialisntcool.gltfapi.client.gltf;

import org.lwjgl.opengl.GL11;

public final class GltfGpuTimingSmoke {
    public static void verify() {
        GltfGpuTiming.start();
        try {
            if (!GltfGpuTiming.snapshot().supported()) {
                System.out.println("GPU timestamp check unavailable on this context");
                return;
            }
            int slot = GltfGpuTiming.begin();
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GltfGpuTiming.end(slot);
            GL11.glFlush();
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (GltfGpuTiming.snapshot().pending() > 0 && System.nanoTime() < deadline) {
                GltfGpuTiming.poll();
                Thread.yield();
            }
            var result = GltfGpuTiming.snapshot();
            if (result.pending() != 0 || result.samples() != 1 || result.nanos() <= 0 || GL11.glGetError() != GL11.GL_NO_ERROR) {
                throw new IllegalStateException("Nonblocking GPU timestamps failed: " + result);
            }
            GltfGpuTiming.start();
            GltfGpuTiming.stop();
            if (!GltfGpuTiming.running()) throw new IllegalStateException("A second user stopped a running measurement");
            GltfGpuTiming.release();
            if (!GltfGpuTiming.running() || GltfGpuTiming.snapshot().minus(result).samples() != 0)
                throw new IllegalStateException("A model reload reset a running measurement");
            var scaled = new GltfGpuTiming.Snapshot(true, 100, 10, 0, 30);
            if (scaled.estimatedNanos() != 400) throw new IllegalStateException("Skipped draws are not estimated");
            GltfGpuTiming.stop();
            if (GltfGpuTiming.running()) throw new IllegalStateException("Timers kept running without a user");
            System.out.println("Nonblocking GPU timestamp regression passed");
        } finally {
            GltfGpuTiming.clear();
        }
    }
}
