package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.api.client.*;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class GltfGpuAnimationTest {
    @Test
    void blendedLayersPreserveHighMorphAndJointIndices() {
        try (var model = GltfGpuAnimationSmoke.rig()) {
            var sample = new GltfAnimationPose.Sample("Move", 1, 0.5f, true);
            var options = GltfRenderOptions.DEFAULT.withPose(new GltfAnimationPose(List.of(
                    new GltfAnimationPose.Layer(GltfAnimationMask.ALL, List.of(sample)))));
            var state = model.renderState(options);
            var primitive = model.primitives().get(0);
            assertSame(options, GltfAnimationLod.sampleProjected(options, 12));
            assertEquals(0.5f, state.morphWeights()[0][31]);
            assertEquals(0.625f, model.skinMatrices(primitive, state)[255 * 16 + 12]);
            var geometry = GltfRenderer.deformedGeometry(model, state, primitive);
            assertEquals(0.25f, geometry.positions()[0], 0.00001f);
            assertTrue(model.renderBounds(options).maximum().x >= 2.25f);
            assertTrue(primitive.activeJoints().get(255));
        }
    }

    @Test
    void aCrowdSharesPosesWithoutSharingEdits() {
        try (var model = GltfGpuAnimationSmoke.rig()) {
            var options = GltfRenderOptions.DEFAULT.withAnimation("Move", 0);
            var first = model.renderState(options);
            for (int i = 1; i <= 20; i++) model.renderState(options.withAnimation("Move", i / 32f));
            assertSame(first, model.renderState(options.withTransform(new Vector3f(42, 0, 0),
                    new Quaternionf(), new Vector3f(2))));
            var offsets = new GltfNodeRotationOffsets().set("part256", new Quaternionf().rotateZ(0.3f));
            var edited = options.withNodeRotationOffsets(offsets);
            var state = model.renderState(edited);
            assertSame(state, model.renderState(edited));
            assertNotSame(first, state);
            offsets.set("part256", new Quaternionf().rotateZ(0.7f));
            assertNotSame(state, model.renderState(edited));
            GltfFrame.begin();
            GltfFrame.begin();
            for (int i = 0; i < 9; i++) model.renderState(options.withAnimation("Move", 2 + i));
            assertNotSame(first, model.renderState(options));
        }
    }

    @Test
    void samplesSmallProjectionsAndPreservesNearbyMotion() {
        var input = GltfRenderOptions.DEFAULT.withAnimation("Move", 0.31f);
        assertSame(input, GltfAnimationLod.sampleProjected(input, 128));
        assertSame(input, GltfAnimationLod.sampleProjected(input, Double.NaN));
        assertEquals(7f / 24, GltfAnimationLod.sampleProjected(input, 64).animationTimeSeconds());
        assertEquals(3f / 12, GltfAnimationLod.sampleProjected(input, 24).animationTimeSeconds());
        assertEquals(1f / 6, GltfAnimationLod.sampleProjected(input, 23).animationTimeSeconds());
        var stats = new GltfModelStatistics(1, 3, 1, 0, new Vector3f(), new Vector3f(3, 4, 0));
        assertEquals(100, stats.projectedDiameter(new Vector3f(-2), 10, 100));
        assertEquals(10, stats.projectedDiameter(new Vector3f(2), 100, 100));
        assertEquals(Double.POSITIVE_INFINITY, stats.projectedDiameter(new Vector3f(2), 0, 100));
    }
}
