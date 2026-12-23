package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.api.client.GltfAnimationMask;
import me.danialisntcool.gltfapi.api.client.GltfAnimationPose;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

final class GltfAnimationMixer {
    private final Map<String, GltfAnimation> animations = new HashMap<>();
    private final Map<GltfAnimationMask, BitSet> masks = new WeakHashMap<>();
    private final List<GltfNode> nodes;
    private final int[] order;
    private final GltfModel model;
    private final GltfAnimation.Cursor cursor = new GltfAnimation.Cursor();
    private final GltfNode.NodePose scratch = new GltfNode.NodePose(
            new Vector3f(), new Quaternionf(), new Vector3f(), new float[GltfPrimitive.MAX_MORPH_TARGETS]);
    private final Quaternionf still = new Quaternionf(), difference = new Quaternionf();
    private float[] remaining;

    GltfAnimationMixer(List<GltfAnimation> animations, List<GltfNode> nodes, int[] order, GltfModel model) {
        for (GltfAnimation animation : animations) this.animations.putIfAbsent(animation.name(), animation);
        this.nodes = nodes;
        this.order = order;
        this.model = model;
    }

    private BitSet resolve(GltfAnimationMask mask) {
        BitSet selected = new BitSet(nodes.size());
        for (int index : order) {
            GltfNode node = nodes.get(index);
            if ((!mask.indices().isEmpty() && mask.indices().contains(index)) || mask.names().contains(node.name())
                    || (mask.descendants() && node.parent() >= 0 && selected.get(node.parent()))) {
                selected.set(index);
            }
        }
        return selected;
    }

    private List<GltfAnimation.Channel> channels(String name) {
        GltfAnimation clip = animations.get(name);
        if (clip != null) return clip.channels();
        model.missing("animation", name);
        return List.of();
    }

    void apply(GltfAnimationPose pose, GltfPoseWorkspace poses) {
        for (GltfAnimationPose.Layer layer : pose.layers()) {
            BitSet mask = layer.mask().all() ? null : masks.computeIfAbsent(layer.mask(), this::resolve);
            var samples = layer.samples();
            if (layer.additive()) {
                for (var source : samples) if (source.weight() != 0) add(source, mask, poses);
                continue;
            }
            boolean blending = samples.size() > 1;
            if (blending) {
                if (remaining == null) remaining = new float[nodes.size() * 4];
                else Arrays.fill(remaining, 0);
                for (int i = 1; i < samples.size(); i++) {
                    var next = samples.get(i);
                    if (next.weight() == 0) continue;
                    for (var channel : channels(next.animation())) {
                        remaining[channel.node() * 4 + channel.path().ordinal()] += next.weight();
                    }
                }
            }
            for (int i = 0; i < samples.size(); i++) {
                var source = samples.get(i);
                if (source.weight() == 0) continue;
                for (var channel : channels(source.animation())) {
                    int node = channel.node();
                    if (mask != null && !mask.get(node)) continue;
                    var target = poses.move(node);
                    float weight = source.weight();
                    if (blending) {
                        int property = node * 4 + channel.path().ordinal();
                        if (i != 0) remaining[property] -= weight;
                        float available = 1 - remaining[property];
                        weight = available <= weight ? 1 : weight / available;
                    }
                    if (weight == 1) {
                        channel.apply(source.timeSeconds(), target, cursor);
                    } else {
                        channel.apply(source.timeSeconds(), scratch, cursor);
                        blend(channel, target, weight);
                    }
                }
            }
        }
    }

    private void add(GltfAnimationPose.Sample source, BitSet mask, GltfPoseWorkspace poses) {
        float weight = source.weight();
        for (var channel : channels(source.animation())) {
            int index = channel.node();
            if (mask != null && !mask.get(index)) continue;
            GltfNode rest = nodes.get(index);
            GltfNode.NodePose target = poses.move(index);
            channel.apply(source.timeSeconds(), scratch, cursor);
            switch (channel.path()) {
                case TRANSLATION -> target.translation().add(scratch.translation().sub(rest.translation()).mul(weight));
                case ROTATION -> target.rotation().mul(still.identity().slerp(difference.set(rest.rotation()).conjugate().mul(scratch.rotation()), weight)).normalize();
                case SCALE -> target.scale().mul(factor(scratch.scale().x, rest.scale().x, weight),
                        factor(scratch.scale().y, rest.scale().y, weight), factor(scratch.scale().z, rest.scale().z, weight));
                case WEIGHTS -> {
                    for (int i = 0; i < channel.components(); i++) target.weights()[i] += (scratch.weights()[i] - rest.weights()[i]) * weight;
                }
            }
        }
    }

    private static float factor(float value, float rest, float weight) {
        return rest == 0 ? 1 : 1 + (value / rest - 1) * weight;
    }

    private void blend(GltfAnimation.Channel channel, GltfNode.NodePose target, float weight) {
        switch (channel.path()) {
            case TRANSLATION -> target.translation().lerp(scratch.translation(), weight);
            case SCALE -> target.scale().lerp(scratch.scale(), weight);
            case ROTATION -> target.rotation().slerp(scratch.rotation(), weight).normalize();
            case WEIGHTS -> {
                for (int i = 0; i < channel.components(); i++) {
                    target.weights()[i] += (scratch.weights()[i] - target.weights()[i]) * weight;
                }
            }
        }
    }
}
