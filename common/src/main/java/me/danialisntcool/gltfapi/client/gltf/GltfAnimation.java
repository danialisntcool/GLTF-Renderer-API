package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.api.client.GltfAnimationClip;
import org.joml.Quaternionf;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

record GltfAnimation(String name, float duration, List<Channel> channels) {
    GltfAnimation {
        var timelines = new java.util.IdentityHashMap<float[], List<Channel>>();
        var order = new java.util.ArrayList<List<Channel>>();
        for (Channel channel : channels) timelines.computeIfAbsent(channel.times, ignored -> {
            order.add(new java.util.ArrayList<>());
            return order.get(order.size() - 1);
        }).add(channel);
        channels = order.stream().flatMap(List::stream).toList();
    }

    GltfAnimationClip timing() {
        var timelines = new HashSet<float[]>();
        int size = 0;
        for (Channel channel : channels) {
            if (timelines.add(channel.times)) size = Math.addExact(size, channel.times.length);
        }
        float[] keys = new float[size];
        int count = 0;
        for (float[] timeline : timelines) {
            System.arraycopy(timeline, 0, keys, count, timeline.length);
            count += timeline.length;
        }
        Arrays.sort(keys);
        count = 0;
        for (float key : keys) {
            if (count == 0 || keys[count - 1] != key) keys[count++] = key;
        }
        return new GltfAnimationClip(duration, count == keys.length ? keys : Arrays.copyOf(keys, count));
    }

    void apply(float requestedTime, GltfPoseWorkspace poses) {
        float time = duration > 0.0F && Float.isFinite(requestedTime) ? requestedTime % duration : 0.0F;
        if (time < 0.0F) {
            time += duration;
        }
        var cursor = new Cursor();
        for (Channel channel : channels) channel.apply(time, poses.move(channel.node()), cursor);
    }

    static final class Cursor {
        private final float[] sample = new float[4];
        private final Quaternionf rotation = new Quaternionf();
        private float[] times;
        private float time;
        private int key;
        private int next;
        private float span;
        private float amount;

        private void seek(float[] times, float time) {
            if (this.times == times && this.time == time) return;
            this.times = times;
            this.time = time;
            int low = 0, high = times.length - 1;
            while (low < high) {
                int middle = (low + high + 1) >>> 1;
                if (times[middle] <= time) low = middle; else high = middle - 1;
            }
            key = low;
            next = Math.min(low + 1, times.length - 1);
            span = times[next] - times[key];
            amount = key == next || time <= times[key] ? 0 : (time - times[key]) / span;
        }
    }

    record Channel(int node, Path path, int components, Interpolation interpolation, float[] times, float[] values) {
        void apply(float time, GltfNode.NodePose pose, Cursor cursor) {
            cursor.seek(times, time);
            int key = cursor.key, next = cursor.next;
            float span = cursor.span, amount = interpolation == Interpolation.STEP ? 0 : cursor.amount;
            float[] sample = cursor.sample;
            if (path == Path.ROTATION && interpolation != Interpolation.CUBICSPLINE) {
                int first = key * components;
                Quaternionf target = pose.rotation().set(values[first], values[first + 1], values[first + 2], values[first + 3]);
                if (amount != 0.0F) {
                    int second = next * components;
                    target.slerp(cursor.rotation.set(values[second], values[second + 1], values[second + 2], values[second + 3]), amount);
                }
                target.normalize();
                return;
            }
            float[] destination = path == Path.WEIGHTS ? pose.weights() : sample;
            if (amount == 0.0F) {
                int first = interpolation == Interpolation.CUBICSPLINE ? (key * 3 + 1) * components : key * components;
                System.arraycopy(values, first, destination, 0, components);
            } else if (interpolation == Interpolation.CUBICSPLINE) {
                cubic(key, next, amount, span, destination);
            } else {
                linear(key, next, amount, destination);
            }
            switch (path) {
                case ROTATION -> pose.rotation().set(sample[0], sample[1], sample[2], sample[3]).normalize();
                case TRANSLATION -> pose.translation().set(sample[0], sample[1], sample[2]);
                case SCALE -> pose.scale().set(sample[0], sample[1], sample[2]);
                case WEIGHTS -> { }
            }
        }

        private void linear(int firstKey, int secondKey, float amount, float[] result) {
            int first = firstKey * components;
            int second = secondKey * components;
            for (int component = 0; component < components; component++) {
                result[component] = values[first + component]
                        + (values[second + component] - values[first + component]) * amount;
            }
        }

        private void cubic(int firstKey, int secondKey, float amount, float span, float[] result) {
            float amount2 = amount * amount;
            float amount3 = amount2 * amount;
            float h00 = 2.0F * amount3 - 3.0F * amount2 + 1.0F;
            float h10 = amount3 - 2.0F * amount2 + amount;
            float h01 = -2.0F * amount3 + 3.0F * amount2;
            float h11 = amount3 - amount2;
            int stride = components * 3;
            int firstValue = firstKey * stride + components;
            int firstOutTangent = firstKey * stride + components * 2;
            int secondInTangent = secondKey * stride;
            int secondValue = secondKey * stride + components;
            for (int component = 0; component < components; component++) {
                result[component] = h00 * values[firstValue + component]
                        + h10 * span * values[firstOutTangent + component]
                        + h01 * values[secondValue + component]
                        + h11 * span * values[secondInTangent + component];
            }
        }
    }

    enum Path {
        TRANSLATION,
        ROTATION,
        SCALE,
        WEIGHTS;

        static Path find(String name) {
            for (Path path : values()) if (path.name().equalsIgnoreCase(name)) return path;
            return null;
        }
    }

    enum Interpolation {
        LINEAR,
        STEP,
        CUBICSPLINE
    }
}
