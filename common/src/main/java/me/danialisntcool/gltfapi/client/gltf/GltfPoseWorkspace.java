package me.danialisntcool.gltfapi.client.gltf;

import java.util.BitSet;
import java.util.List;

final class GltfPoseWorkspace {
    private final List<GltfNode> nodes;
    private final GltfNode.NodePose[] poses;
    private final BitSet moved;

    GltfPoseWorkspace(List<GltfNode> nodes) {
        this.nodes = nodes;
        poses = new GltfNode.NodePose[nodes.size()];
        moved = new BitSet(nodes.size());
    }

    void begin() {
        moved.clear();
    }

    GltfNode.NodePose move(int node) {
        if (moved.get(node)) return poses[node];
        moved.set(node);
        if (poses[node] == null) return poses[node] = nodes.get(node).pose();
        nodes.get(node).rest(poses[node]);
        return poses[node];
    }

    GltfNode.NodePose moved(int node) {
        return moved.get(node) ? poses[node] : null;
    }
}
