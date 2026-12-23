package me.danialisntcool.gltfapi.api.client;

import me.danialisntcool.gltfapi.client.GltfClientConfig;
import me.danialisntcool.gltfapi.client.gltf.GltfFrame;

import java.util.List;
import java.util.Objects;

// Keep one selector per object so switches stay stable.
public final class GltfScreenLod {
    // Used while the projected diameter is at least this many pixels.
    public record Level(GltfModelHandle model, double minimumPixels) {
        public Level {
            Objects.requireNonNull(model);
            if (!(minimumPixels >= 0) || minimumPixels == Double.POSITIVE_INFINITY) {
                throw new IllegalArgumentException("LOD size must be finite and nonnegative");
            }
        }
    }

    private final List<Level> levels;
    private final double hysteresis;
    private final double transitionSeconds;

    public GltfScreenLod(List<Level> levels) {
        this(levels, 0.1, 0.25);
    }

    // Hysteresis is a fraction of each threshold. Both levels are drawn during a transition.
    public GltfScreenLod(List<Level> levels, double hysteresis, double transitionSeconds) {
        if (levels.isEmpty()) throw new IllegalArgumentException("Screen LOD requires at least one level");
        this.levels = List.copyOf(levels);
        for (int index = 1; index < levels.size(); index++) {
            if (levels.get(index).minimumPixels() >= levels.get(index - 1).minimumPixels()) {
                throw new IllegalArgumentException("LOD sizes must be strictly decreasing");
            }
        }
        if (!(hysteresis >= 0 && hysteresis < 1)) throw new IllegalArgumentException("Hysteresis must be in [0, 1)");
        if (!(transitionSeconds >= 0 && transitionSeconds <= 2)) throw new IllegalArgumentException("Transition must last 0 to 2 seconds");
        this.hysteresis = hysteresis;
        this.transitionSeconds = transitionSeconds;
        if (transitionSeconds > 0 && levels.size() > 1) GltfFrame.expectFades();
    }

    public List<Level> levels() {
        return levels;
    }

    public Selector selector() {
        return new Selector(this);
    }

    int select(double pixels, int current) {
        int index = 0;
        while (index < levels.size() - 1 && pixels < levels.get(index).minimumPixels()) index++;
        if (current < 0 || index == current) return index;
        double threshold = levels.get(Math.min(index, current)).minimumPixels();
        if (Math.abs(index - current) > 1) return index;
        boolean settled = index > current ? pixels < threshold * (1 - hysteresis) : pixels > threshold * (1 + hysteresis);
        return settled ? index : current;
    }

    // Loading can fail for single levels. The nearest one that is loaded takes over, coarser levels first.
    GltfModelHandle loaded(GltfModelHandle wanted) {
        if (wanted.isLoaded()) return wanted;
        int index = 0;
        while (index < levels.size() - 1 && !levels.get(index).model().equals(wanted)) index++;
        for (int next = index + 1; next < levels.size(); next++) if (levels.get(next).model().isLoaded()) return levels.get(next).model();
        for (int next = index - 1; next >= 0; next--) if (levels.get(next).model().isLoaded()) return levels.get(next).model();
        return wanted;
    }

    public static final class Selector {
        private static final double RESET_SECONDS = 1;
        private final GltfScreenLod lod;
        private int current = -1;
        private int previous = -1;
        private double changed;
        private double updated = Double.NEGATIVE_INFINITY;
        private long frame = Long.MIN_VALUE;

        private Selector(GltfScreenLod lod) {
            this.lod = lod;
        }

        public GltfScreenLod lod() {
            return lod;
        }

        // The model on screen now, which is another level if this one could not be loaded.
        public GltfModelHandle visibleModel() {
            return lod.loaded(lod.levels.get(level()).model());
        }

        public int level() {
            return Math.max(0, current);
        }

        private double largest;
        private boolean severalViews;

        // Repeated calls in one frame keep the first result. When a mirror and the main view both draw the object,
        // the larger size of the previous frame decides for both.
        public void update(double pixels) {
            update(pixels, GltfFrame.index(), GltfFrame.seconds());
        }

        void update(double pixels, long frame, double seconds) {
            if (Double.isNaN(pixels)) throw new IllegalArgumentException("Projected size is not a number");
            if (this.frame == frame) {
                severalViews |= pixels != largest;
                largest = Math.max(largest, pixels);
                return;
            }
            double decisive = severalViews && this.frame == frame - 1 ? Math.max(pixels, largest) : pixels;
            largest = pixels;
            severalViews = false;
            this.frame = frame;
            decide(decisive, seconds);
        }

        private void decide(double pixels, double seconds) {
            boolean stale = seconds - updated > RESET_SECONDS;
            updated = seconds;
            if (previous >= 0 && (stale || seconds - changed >= lod.transitionSeconds)) previous = -1;
            if (previous >= 0) return;
            int next = lod.select(pixels, stale ? -1 : current);
            if (next == current) return;
            if (current >= 0 && !stale && lod.transitionSeconds > 0 && !lod.levels.get(next).model().equals(lod.levels.get(current).model())) {
                previous = current;
                changed = seconds;
            }
            current = next;
        }

        public float transition() {
            if (previous < 0) return 0;
            return (float) Math.max(0.001, Math.min(0.999, (updated - changed) / lod.transitionSeconds));
        }

        GltfModelHandle model() {
            return lod.levels.get(level()).model();
        }

        GltfModelHandle previousModel() {
            return previous < 0 ? null : lod.levels.get(previous).model();
        }

        GltfModelHandle shadowModel() {
            int bias = GltfClientConfig.SHADOW_LOD_BIAS.get();
            return lod.levels.get(Math.min(lod.levels.size() - 1, level() + bias)).model();
        }
    }
}
