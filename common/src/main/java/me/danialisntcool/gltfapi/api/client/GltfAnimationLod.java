package me.danialisntcool.gltfapi.api.client;

import java.util.Objects;

/** Keeps animation sampling at full rate nearby and shares sampled poses farther away. */
public record GltfAnimationLod(double fullRateDistance, int distantSamplesPerSecond) {
    public static final GltfAnimationLod FULL_RATE = new GltfAnimationLod(Double.POSITIVE_INFINITY, 1);

    /** Adaptive entity policy. Direct sample(options, distance) calls use its distance fallback. */
    public static final GltfAnimationLod SCREEN_SPACE = new GltfAnimationLod(32, 12);
    private static final GltfAnimationLod SMALL = new GltfAnimationLod(0, 24);
    private static final GltfAnimationLod DISTANT = new GltfAnimationLod(0, 12);
    private static final GltfAnimationLod TINY = new GltfAnimationLod(0, 6);

    /** Quantizes visual samples only. Controller time, events and exact samples remain independent. */
    public static GltfRenderOptions sampleProjected(GltfRenderOptions options, double diameterPixels) {
        Objects.requireNonNull(options);
        if (!(diameterPixels > 0) || diameterPixels >= 128 || !options.animated()) return options;
        GltfAnimationLod rate = diameterPixels < 24 ? TINY : diameterPixels < 64 ? DISTANT : SMALL;
        return rate.sample(options, 1);
    }

    public GltfAnimationLod {
        if (Double.isNaN(fullRateDistance) || fullRateDistance < 0 || distantSamplesPerSecond < 1) {
            throw new IllegalArgumentException("Animation LOD requires a non-negative distance and a positive sample rate");
        }
    }

    public GltfRenderOptions sample(GltfRenderOptions options, double distance) {
        Objects.requireNonNull(options);
        if (Double.isNaN(distance) || distance < 0) {
            throw new IllegalArgumentException("Animation LOD distance must be non-negative");
        }
        if (distance <= fullRateDistance || !options.animated()) return options;
        if (options.animationPose() != null) {
            GltfAnimationPose sampled = options.animationPose().quantized(this);
            return sampled == options.animationPose() ? options : options.withPose(sampled);
        }
        float time = options.animationTimeSeconds();
        if (!Float.isFinite(time)) return options;
        float sampled = quantize(time);
        return sampled == time ? options : options.withAnimation(options.animation(), sampled);
    }

    float quantize(float time) {
        double bucket = Math.floor((double) time * distantSamplesPerSecond);
        float next = (float) ((bucket + 1) / distantSamplesPerSecond);
        // A sample boundary such as 0.7 seconds can be represented by the float just below it.
        return next == time ? next : (float) (bucket / distantSamplesPerSecond);
    }
}
