package me.danialisntcool.gltfapi.api.client;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

// Advance it on the client tick, not while drawing.
public final class GltfAnimationController {
    public enum Playback { LOOP, ONCE, PING_PONG }

    private Map<String, GltfAnimationClip> clips;
    private GltfModelHandle source;
    private final Map<String, GltfAnimationLayer> layers = new LinkedHashMap<>();
    private final ArrayList<Runnable> pending = new ArrayList<>();
    private GltfAnimationPose cached;
    private double cachedOffset;
    private boolean advancing;

    public GltfAnimationController(Map<String, GltfAnimationClip> clips) {
        this.clips = Map.copyOf(clips);
    }

    public static GltfAnimationController following(GltfModelHandle model) {
        var controller = new GltfAnimationController(Map.of());
        controller.source = model;
        return controller;
    }

    private void refresh() {
        if (source != null) refreshClips(source.animationClips());
    }

    public void refreshClips(Map<String, GltfAnimationClip> replacements) {
        if (clips == replacements) return;
        clips = Map.copyOf(replacements);
        for (var layer : layers.values()) layer.refreshClips(clips);
        invalidate();
    }

    public GltfAnimationLayer layer(String name) {
        Objects.requireNonNull(name);
        refresh();
        GltfAnimationLayer layer = layers.get(name);
        if (layer == null) {
            layer = new GltfAnimationLayer(clips, source != null, this::invalidate);
            layers.put(name, layer);
        }
        return layer;
    }

    private void invalidate() {
        cached = null;
    }

    public void advance(double seconds) {
        checkSeconds(seconds);
        refresh();
        if (advancing) throw new IllegalStateException("Animation updates cannot be nested");
        advancing = true;
        try {
            for (GltfAnimationLayer layer : layers.values()) layer.advance(seconds, pending);
            for (Runnable callback : pending) callback.run();
        } finally {
            pending.clear();
            advancing = false;
        }
    }

    public GltfAnimationPose pose() {
        return pose(0);
    }

    public GltfAnimationPose pose(double aheadSeconds) {
        checkSeconds(aheadSeconds);
        refresh();
        if (cached != null && aheadSeconds == cachedOffset) return cached;
        GltfAnimationPose.Layer first = null;
        ArrayList<GltfAnimationPose.Layer> result = null;
        for (GltfAnimationLayer layer : layers.values()) {
            var sampled = layer.sample(aheadSeconds);
            if (sampled == null) continue;
            if (first == null) {
                first = sampled;
            } else {
                if (result == null) {
                    result = new ArrayList<>(layers.size());
                    result.add(first);
                }
                result.add(sampled);
            }
        }
        cachedOffset = aheadSeconds;
        cached = first == null ? GltfAnimationPose.EMPTY : new GltfAnimationPose(result == null ? List.of(first) : result);
        return cached;
    }

    static void checkSeconds(double seconds) {
        if (!Double.isFinite(seconds) || seconds < 0) throw new IllegalArgumentException("Expected non-negative seconds");
    }
}
