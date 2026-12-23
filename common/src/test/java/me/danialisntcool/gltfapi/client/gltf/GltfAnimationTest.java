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
        var pose = new GltfNode.NodePose(new Vector3f(), new Quaternionf(), new Vector3f(1), new float[1]);
        GltfNode.NodePose[] poses = {pose};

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
}
