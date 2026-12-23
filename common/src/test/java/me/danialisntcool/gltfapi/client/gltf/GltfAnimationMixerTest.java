package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.api.client.GltfAnimationController;
import me.danialisntcool.gltfapi.api.client.GltfAnimationLod;
import me.danialisntcool.gltfapi.api.client.GltfAnimationMask;
import me.danialisntcool.gltfapi.api.client.GltfAnimationPose;
import me.danialisntcool.gltfapi.api.client.GltfNodeRotationOffsets;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import net.minecraft.resources.ResourceLocation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static me.danialisntcool.gltfapi.api.client.GltfAnimationController.Playback.*;
import static me.danialisntcool.gltfapi.client.gltf.GltfAnimation.Path.*;
import static org.junit.jupiter.api.Assertions.*;

class GltfAnimationMixerTest {
    private static GltfAnimation.Channel constant(int node, GltfAnimation.Path path, float... values) {
        return new GltfAnimation.Channel(node, path, values.length, GltfAnimation.Interpolation.STEP,
                new float[]{0}, values);
    }

    private static GltfNode node(String name, int parent, int... children) {
        return new GltfNode(name, parent, children, -1, -1, null,
                new Vector3f(), new Quaternionf(), new Vector3f(1), new float[]{0, 0});
    }

    private final GltfModel model = new GltfModel(ResourceLocation.fromNamespaceAndPath("test", "layers"),
            List.of(), Map.of(), List.of(node("body", -1, 1), node("arm", 0, 2), node("hand", 1)),
            List.of(new GltfScene("scene", new int[]{0})), 0,
            List.of(new GltfAnimation("rest", 1, List.of(constant(0, TRANSLATION, 2, 0, 0),
                            constant(1, TRANSLATION, 0, 2, 0), constant(1, WEIGHTS, 1, 0))),
                    new GltfAnimation("raise", 1, List.of(constant(0, TRANSLATION, 12, 0, 0),
                            constant(1, TRANSLATION, 0, 6, 0), constant(2, TRANSLATION, 0, 0, 8),
                            constant(1, WEIGHTS, 0, 1))),
                    new GltfAnimation("turn", 1, List.of(constant(0, ROTATION, 0, 0, 1, 0),
                            constant(1, SCALE, 1, 3, 1))),
                    new GltfAnimation("move", 1.05f, List.of(new GltfAnimation.Channel(0, TRANSLATION, 3,
                            GltfAnimation.Interpolation.LINEAR, new float[]{0, 1.05f}, new float[]{0,0,0,10,0,0})))), List.of());
    private final GltfAnimationController controller = new GltfAnimationController(model.animationClips());

    private GltfRenderState pose() {
        return model.renderState(GltfRenderOptions.DEFAULT.withPose(controller.pose()));
    }

    @Test
    void blendsTranslationsScalesRotationsAndMorphWeightsByChannel() {
        var base = controller.layer("base").state("rest", "rest", LOOP).state("raise", "raise", LOOP)
                .state("turn", "turn", LOOP).play("rest");
        var rest = pose();
        base.play("raise", 1);
        controller.advance(0.5);
        var middle = pose();
        assertEquals(7, middle.transforms()[0].m30());
        assertEquals(4, middle.transforms()[1].m31());
        assertEquals(4, middle.transforms()[2].m32());
        assertArrayEquals(new float[]{0.5f, 0.5f}, middle.morphWeights()[1]);
        assertArrayEquals(new float[]{1, 0}, rest.morphWeights()[1]);
        base.play("turn", 1);
        assertSame(middle, pose());
        controller.advance(0.5);
        var interrupted = pose();
        assertEquals(3.5, interrupted.transforms()[0].m30(), 1e-5);
        assertEquals(1, interrupted.transforms()[0].m01(), 1e-5);
        assertEquals(-2, interrupted.transforms()[1].m10(), 1e-5);
        assertArrayEquals(new float[]{0.25f, 0.25f}, interrupted.morphWeights()[1], 1e-5f);
        controller.advance(0.5);
        assertEquals(0, pose().transforms()[0].m30());
        assertArrayEquals(new float[]{0, 0}, pose().morphWeights()[1]);
    }

    @Test
    void namedAndIndexedMasksPreserveLowerChannelsAndParentTransforms() {
        controller.layer("base").state("rest", "rest", LOOP).play("rest");
        var overlay = controller.layer("arm").state("raise", "raise", LOOP).play("raise")
                .mask(GltfAnimationMask.nodes("arm")).weight(0.5f);
        var arm = pose();
        assertEquals(2, arm.transforms()[0].m30());
        assertEquals(4, arm.transforms()[2].m31());
        assertEquals(0, arm.transforms()[2].m32());
        overlay.mask(GltfAnimationMask.subtrees("arm"));
        assertEquals(4, pose().transforms()[2].m32());
        overlay.mask(GltfAnimationMask.indices(2));
        assertEquals(2, pose().transforms()[1].m31());
        assertEquals(4, pose().transforms()[2].m32());
        overlay.stop(1);
        controller.advance(0.5);
        assertEquals(2, pose().transforms()[2].m32());
    }

    @Test
    void oneShotKeepsExactLastKeyThroughLodWhileLegacyAnimationLoops() {
        var base = controller.layer("base").state("move", "move", ONCE).play("move");
        var lod = new GltfAnimationLod(2, 10);
        controller.advance(0.43);
        var sampled = lod.sample(GltfRenderOptions.DEFAULT.withPose(controller.pose()), 10);
        controller.advance(0.04);
        assertSame(model.renderState(sampled),
                model.renderState(lod.sample(GltfRenderOptions.DEFAULT.withPose(controller.pose()), 10)));
        assertNotSame(pose(), model.renderState(sampled));
        controller.advance(1);
        assertTrue(base.finished());
        var end = GltfRenderOptions.DEFAULT.withPose(controller.pose()).withScene("scene")
                .withTransform(new Vector3f(), new Quaternionf(), new Vector3f(1))
                .withNodeRotationOffsets(new GltfNodeRotationOffsets());
        assertSame(end, lod.sample(end, 25));
        assertFalse(model.supportsIconCache(end));
        assertEquals(10, model.renderState(end).transforms()[0].m30());
        assertEquals(0, model.renderState(end.withAnimation("move", 1.05f)).transforms()[0].m30());
        assertFalse(end.withPose(GltfAnimationPose.EMPTY).animated());
    }

    @Test
    void timingCombinesSharedAndDistinctSamplerTimesOnce() {
        float[] shared = {0, 1};
        var clip = new GltfAnimation("multi", 1, List.of(
                new GltfAnimation.Channel(0, TRANSLATION, 3, GltfAnimation.Interpolation.LINEAR, shared, new float[6]),
                new GltfAnimation.Channel(1, TRANSLATION, 3, GltfAnimation.Interpolation.STEP, shared, new float[6]),
                new GltfAnimation.Channel(0, SCALE, 3, GltfAnimation.Interpolation.STEP, new float[]{0.5f, 1}, new float[6])));
        var timing = clip.timing();
        assertEquals(3, timing.keyframeCount());
        assertEquals(0.5f, timing.keyframeTime(1));
        assertSame(model.animationClips(), model.animationClips());
    }

    @Test
    void independentInstancesShareOnlyIdenticalSnapshotsAndRespectLiveOffsets() {
        controller.layer("base").state("move", "move", ONCE).play("move");
        var second = new GltfAnimationController(model.animationClips());
        second.layer("other").state("move", "move", ONCE).play("move");
        var a = pose();
        assertSame(a, model.renderState(GltfRenderOptions.DEFAULT.withPose(second.pose())));
        var offsets = new GltfNodeRotationOffsets().set("body", new Quaternionf().rotateY(1));
        var old = GltfRenderOptions.DEFAULT.withPose(second.pose()).withNodeRotationOffsets(offsets);
        var previous = model.renderState(old);
        offsets.set("body", new Quaternionf().rotateY(2));
        assertNotSame(previous, model.renderState(old));
        controller.advance(0.2);
        assertNotSame(a, pose());
        assertSame(a, model.renderState(GltfRenderOptions.DEFAULT.withPose(second.pose())));
    }

    @Test
    void additiveLayersAddTheirMovementToTheLayersBelow() {
        controller.layer("base").state("rest", "rest", LOOP).play("rest");
        var extra = controller.layer("extra").state("raise", "raise", LOOP).state("turn", "turn", LOOP).additive(true).weight(0.5f).play("raise");
        var raised = pose();
        assertEquals(2 + 6, raised.transforms()[0].m30(), 1e-5);
        assertEquals(2 + 3, raised.transforms()[1].m31(), 1e-5);
        assertEquals(4, raised.transforms()[2].m32(), 1e-5);
        assertArrayEquals(new float[]{1, 0.5f}, raised.morphWeights()[1], 1e-6f);
        extra.play("turn");
        var turned = pose();
        assertEquals(1, turned.transforms()[0].m01(), 1e-5);
        assertEquals(2, turned.transforms()[1].m11() + Math.abs(turned.transforms()[1].m10()), 1e-5);
        extra.weight(0);
        assertEquals(2, pose().transforms()[0].m30());
        extra.weight(1).mask(GltfAnimationMask.nodes("hand")).play("raise");
        assertEquals(2, pose().transforms()[0].m30());
        assertEquals(8, pose().transforms()[2].m32(), 1e-5);
    }
}
