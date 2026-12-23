package me.danialisntcool.gltfapi.client.gltf;

import static me.danialisntcool.gltfapi.client.gltf.GltfMemoryProbe.MIB;

final class GltfTextureBudget {
    private static final long POLL_NANOS = 2_000_000_000L;
    private static final int RECOVERY_SAMPLES = 3;
    private final GltfMemoryProbe probe;
    private long limit;
    private long lastSample;
    private long recoveryTarget = Long.MAX_VALUE;
    private int goodSamples;
    private int failures;

    private GltfTextureBudget(GltfMemoryProbe probe, long initial, long now) {
        this.probe = probe;
        limit = initial;
        lastSample = now;
    }

    static GltfTextureBudget fixed(long bytes) {
        return new GltfTextureBudget(null, bytes, 0);
    }

    static GltfTextureBudget automatic(GltfMemoryProbe probe, long now) {
        long initial = probe.target(0);
        if (initial == GltfMemoryProbe.UNKNOWN) initial = Math.min(probe.ceiling(), 128 * MIB);
        return new GltfTextureBudget(probe, Math.max(16 * MIB, initial), now);
    }

    long limit() {
        return limit;
    }

    String description() {
        return probe == null ? "MANUAL" : "AUTO (" + probe.source() + ")";
    }

    void update(long now, long minimum, long allocated) {
        if (probe == null || probe.freeBytes() == null || now - lastSample < POLL_NANOS) return;
        lastSample = now;
        long target = probe.target(allocated);
        if (target == GltfMemoryProbe.UNKNOWN) {
            resetRecovery();
            if (++failures >= 3) limit = Math.max(minimum, Math.min(limit, 128 * MIB));
            return;
        }
        failures = 0;
        target = Math.max(minimum, target);
        long margin = Math.max(4 * MIB, limit / 10);
        if (target <= limit || target - limit < margin && target < probe.ceiling()) {
            resetRecovery();
            if (target == minimum || limit - target >= margin) limit = target;
            return;
        }
        recoveryTarget = Math.min(recoveryTarget, target);
        if (++goodSamples >= RECOVERY_SAMPLES) {
            long step = Math.max(32 * MIB, probe.ceiling() / 8);
            limit = Math.min(recoveryTarget, limit + step);
            resetRecovery();
        }
    }

    private void resetRecovery() {
        goodSamples = 0;
        recoveryTarget = Long.MAX_VALUE;
    }
}
