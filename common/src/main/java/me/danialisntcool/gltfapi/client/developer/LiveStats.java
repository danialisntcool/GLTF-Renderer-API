package me.danialisntcool.gltfapi.client.developer;

import me.danialisntcool.gltfapi.client.gltf.GltfGpuTiming;
import me.danialisntcool.gltfapi.client.gltf.GltfRenderMetrics;

import java.util.Arrays;

final class LiveStats {
    private static final long WINDOW = 500_000_000L;
    private final long[] frames = new long[1024];
    private int count;
    private long started, last;
    private GltfRenderMetrics.Snapshot before;
    private GltfRenderMetrics.VisibilitySnapshot visibilityBefore;
    private GltfGpuTiming.Snapshot gpuBefore;
    private long trianglesBefore;
    private boolean timing;

    // Values are averages per frame over the last half second. A negative GPU time means it is not available.
    record Sample(double frame, double slowest, double submit, double gpu, double draws, double instanced, double triangles, double requests,
                  double culled, double occluded, double parts, double impostors, double uploads) {
    }

    private Sample latest;

    void frame() {
        long now = System.nanoTime();
        if (before == null) {
            begin(now);
            return;
        }
        if (count < frames.length) frames[count++] = now - last;
        last = now;
        if (now - started >= WINDOW) {
            latest = sample(now);
            begin(now);
        }
    }

    private void begin(long now) {
        started = last = now;
        count = 0;
        before = GltfRenderMetrics.snapshot();
        visibilityBefore = GltfRenderMetrics.visibilitySnapshot();
        trianglesBefore = GltfRenderMetrics.triangles();
        if (!timing) GltfGpuTiming.start();
        timing = true;
        gpuBefore = GltfGpuTiming.snapshot();
    }

    private Sample sample(long now) {
        double total = Math.max(1, count);
        var counts = GltfRenderMetrics.snapshot().minus(before);
        var visibility = GltfRenderMetrics.visibilitySnapshot().minus(visibilityBefore);
        var gpu = GltfGpuTiming.snapshot().minus(gpuBefore);
        double gpuTime = gpu.supported() ? gpu.estimatedNanos() / 1e6 / total : -1;
        double slowest = Arrays.stream(frames, 0, count).max().orElse(0) / 1e6;
        return new Sample((now - started) / 1e6 / total, slowest, counts.submitNanos() / 1e6 / total, gpuTime, counts.draws() / total,
                counts.instancedDraws() / total, (GltfRenderMetrics.triangles() - trianglesBefore) / total, counts.submissions() / total,
                counts.culled() / total, visibility.occluded() / total, visibility.nodesCulled() / total, visibility.impostors() / total,
                counts.uploadedBytes() / total);
    }

    Sample latest() {
        return latest;
    }

    void stop() {
        if (before == null) return;
        before = null;
        latest = null;
        if (timing) GltfGpuTiming.stop();
        timing = false;
    }
}