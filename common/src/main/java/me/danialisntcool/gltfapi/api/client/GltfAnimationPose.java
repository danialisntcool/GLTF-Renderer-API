package me.danialisntcool.gltfapi.api.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Immutable local-space animation samples, ordered from the base layer to the highest override. */
public record GltfAnimationPose(List<Layer> layers) {
    public static final GltfAnimationPose EMPTY = new GltfAnimationPose(List.of());

    public GltfAnimationPose {
        layers = List.copyOf(layers);
    }

    /** Each property receives the remaining weight from the layer beneath it. */
    public record Layer(GltfAnimationMask mask, List<Sample> samples) {
        public Layer {
            Objects.requireNonNull(mask);
            samples = List.copyOf(samples);
            double total = 0;
            for (Sample sample : samples) total += sample.weight();
            if (total > 1.000001) throw new IllegalArgumentException("Layer weights exceed one");
        }
    }

    /** Time is sampled directly, including the final key. Exact samples bypass distance quantization. */
    public record Sample(String animation, float timeSeconds, float weight, boolean exact) {
        public Sample(String animation, float timeSeconds, float weight) {
            this(animation, timeSeconds, weight, false);
        }

        public Sample {
            Objects.requireNonNull(animation);
            if (!Float.isFinite(timeSeconds) || timeSeconds < 0 || !Float.isFinite(weight) || weight < 0 || weight > 1) {
                throw new IllegalArgumentException("Invalid animation time or weight");
            }
        }
    }

    GltfAnimationPose quantized(GltfAnimationLod lod) {
        ArrayList<Layer> result = null;
        for (int i = 0; i < layers.size(); i++) {
            Layer layer = layers.get(i);
            ArrayList<Sample> changed = null;
            for (int j = 0; j < layer.samples.size(); j++) {
                Sample sample = layer.samples.get(j);
                if (sample.exact) continue;
                float time = lod.quantize(sample.timeSeconds);
                if (time == sample.timeSeconds) continue;
                if (changed == null) changed = new ArrayList<>(layer.samples);
                changed.set(j, new Sample(sample.animation, time, sample.weight));
            }
            if (changed != null) {
                if (result == null) result = new ArrayList<>(layers);
                result.set(i, new Layer(layer.mask, changed));
            }
        }
        return result == null ? this : new GltfAnimationPose(result);
    }
}
