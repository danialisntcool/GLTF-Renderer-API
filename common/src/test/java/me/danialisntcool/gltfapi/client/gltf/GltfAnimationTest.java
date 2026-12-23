package me.danialisntcool.gltfapi.client.gltf;

import java.util.List;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class GltfAnimationTest {
    @Test
    void clampsLinearAndCubicChannelsBeforeTheirFirstKey() {
        float[] keys = {2.0f, 4.0f};
        var translation = new GltfAnimation.Channel(0, GltfAnimation.Path.TRANSLATION, 3,
                GltfAnimation.Interpolation.LINEAR, keys, new float[]{10, 0, 0, 20, 0, 0});
        var weights = new GltfAnimation.Channel(0, GltfAnimation.Path.WEIGHTS, 1,
                GltfAnimation.Interpolation.CUBICSPLINE, keys, new float[]{-2, 0.25f, 0, 0, 0.75f, 2});
        var animation = new GltfAnimation("Move", 6, List.of(translation, weights));
        var poses = new GltfPoseWorkspace(List.of(new GltfNode("Node", -1, new int[0], -1, -1, null,
                new Vector3f(), new Quaternionf(), new Vector3f(1), new float[1])));
        poses.begin();
        var pose = poses.move(0);

        animation.apply(1, poses);
        assertEquals(10, pose.translation().x);
        assertEquals(0.25f, pose.weights()[0]);
        animation.apply(3, poses);
        assertEquals(15, pose.translation().x);
        assertEquals(0.5f, pose.weights()[0]);
        animation.apply(5, poses);
        assertEquals(20, pose.translation().x);
        assertEquals(0.75f, pose.weights()[0]);
        animation.apply(-3, poses);
        assertEquals(15, pose.translation().x);
    }

    @Test
    void channelsWithDifferentKeyTimesKeepTheirOwnValues() {
        float[] slow = {0, 4}, fast = {0, 1, 2};
        var animation = new GltfAnimation("Mixed", 4, List.of(channel(0, slow, 0, 8), channel(1, fast, 0, 10, 30), channel(2, slow, 0, 4),
                new GltfAnimation.Channel(3, GltfAnimation.Path.TRANSLATION, 3, GltfAnimation.Interpolation.STEP, slow, new float[]{5, 0, 0, 9, 0, 0})));
        var node = new GltfNode("Node", -1, new int[0], -1, -1, null, new Vector3f(7, 0, 0), new Quaternionf(), new Vector3f(1), new float[0]);
        var poses = new GltfPoseWorkspace(List.of(node, node, node, node, node));
        for (float[] expected : new float[][]{{1.5F, 3, 20, 1.5F, 5}, {3.5F, 7, 30, 3.5F, 5}, {0.5F, 1, 5, 0.5F, 5}}) {
            poses.begin();
            animation.apply(expected[0], poses);
            for (int index = 0; index < 4; index++) assertEquals(expected[index + 1], poses.moved(index).translation().x, 0.0001F);
            assertEquals(null, poses.moved(4));
            assertEquals(7, poses.move(4).translation().x);
            poses.move(4).translation().set(99);
        }
    }

    private static GltfAnimation.Channel channel(int node, float[] times, float... x) {
        float[] values = new float[x.length * 3];
        for (int key = 0; key < x.length; key++) values[key * 3] = x[key];
        return new GltfAnimation.Channel(node, GltfAnimation.Path.TRANSLATION, 3, GltfAnimation.Interpolation.LINEAR, times, values);
    }
}
