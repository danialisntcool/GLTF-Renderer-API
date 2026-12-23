package me.danialisntcool.gltfapi.api.client;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Keep one controller per animated instance. Advance it on the client tick, independently of render passes. */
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
        // The clips are read on first use, so common code can create the controller on a server.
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

    /** Layers override earlier layers in the order they were first requested. */
    public GltfAnimationLayer layer(String name) {
        Objects.requireNonNull(name);
        refresh();
        GltfAnimationLayer layer = layers.get(name);
        if (layer == null) {
            layer = new GltfAnimationLayer(clips, this::invalidate);
            layers.put(name, layer);
        }
        return layer;
    }

    private void invalidate() {
        cached = null;
    }

    /** Evaluates state guards once, advances all layers and then dispatches callbacks in layer order. */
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

    /** Projects the current clips and fades ahead for partial ticks without running guards or events. */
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
