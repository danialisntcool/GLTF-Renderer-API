package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.api.client.GltfAnimationPose;
import me.danialisntcool.gltfapi.api.client.GltfNodeOverrides;
import me.danialisntcool.gltfapi.api.client.GltfNodeRotationOffsets;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;

import java.util.LinkedHashMap;
import java.util.Map;

final class GltfBatchPoses {
    private record Key(GltfModel model, String animation, int time, String scene, GltfNodeRotationOffsets rotations,
                       GltfAnimationPose pose, GltfNodeOverrides nodes) {}

    private final Map<Key, GltfRenderState> states = new LinkedHashMap<>(16, 0.75f, true);
    private int nodes;
    private GltfModel lastModel;
    private GltfRenderOptions lastOptions;
    private GltfRenderState lastState;
    private long lastRevision;

    GltfRenderState get(GltfModel model, GltfRenderOptions options) {
        if (!options.animated() && options.nodes().isEmpty() && options.nodeRotationOffsets().isEmpty())
            return model.renderState(options);
        var offsets = options.nodeRotationOffsets();
        if (model == lastModel && options == lastOptions && offsets.revision() == lastRevision) {
            GltfRenderMetrics.poseHit();
            return lastState;
        }
        Key key = new Key(model, options.animation(), options.animation() == null ? 0
                : Float.floatToIntBits(options.animationTimeSeconds()), options.scene(),
                offsets.isEmpty() ? null : offsets.snapshot(), options.animationPose(), options.nodes());
        var state = states.get(key);
        if (state != null) {
            GltfRenderMetrics.poseHit();
            return state;
        }
        state = model.renderState(options);
        int count = state.transforms().length;
        if (count > 65536) return state;
        while (states.size() >= 256 || nodes + count > 65536) {
            var iterator = states.values().iterator();
            nodes -= iterator.next().transforms().length;
            iterator.remove();
        }
        nodes += count;
        states.put(key, state);
        lastModel = model;
        lastOptions = options;
        lastRevision = offsets.revision();
        lastState = state;
        return state;
    }

    void clear() {
        states.clear();
        lastModel = null;
        lastOptions = null;
        lastState = null;
        nodes = 0;
    }
}
