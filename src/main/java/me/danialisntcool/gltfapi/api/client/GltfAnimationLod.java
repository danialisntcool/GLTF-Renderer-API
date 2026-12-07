package me.danialisntcool.gltfapi.api.client;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import java.util.Objects;

/** Keeps animation sampling at full rate nearby and shares sampled poses farther away. */
@OnlyIn(Dist.CLIENT)
public record GltfAnimationLod(double fullRateDistance, int distantSamplesPerSecond) {
    public static final GltfAnimationLod FULL_RATE = new GltfAnimationLod(Double.POSITIVE_INFINITY, 1);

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
        float time = options.animationTimeSeconds();
        if (distance <= fullRateDistance || options.animation() == null || !Float.isFinite(time)) {
            return options;
        }
        double bucket = Math.floor((double) time * distantSamplesPerSecond);
        float next = (float) ((bucket + 1) / distantSamplesPerSecond);
        // A sample boundary such as 0.7 seconds can be represented by the float just below it.
        float sampled = next == time ? next : (float) (bucket / distantSamplesPerSecond);
        return sampled == time ? options : options.withAnimation(options.animation(), sampled);
    }
}
