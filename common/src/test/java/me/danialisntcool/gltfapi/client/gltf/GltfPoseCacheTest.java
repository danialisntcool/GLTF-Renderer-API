package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.api.client.GltfAnimationLod;
import me.danialisntcool.gltfapi.api.client.GltfNodeRotationOffsets;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import me.danialisntcool.gltfapi.generated.ModMetadata;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class GltfPoseCacheTest {
    private GltfModel model() {
        GltfNode node = new GltfNode("Root", -1, new int[0], -1, -1, null,
                new Vector3f(), new Quaternionf(), new Vector3f(1), new float[0]);
        GltfAnimation animation = new GltfAnimation("Move", 10, List.of(new GltfAnimation.Channel(
                0, GltfAnimation.Path.TRANSLATION, 3, GltfAnimation.Interpolation.LINEAR,
                new float[]{0, 10}, new float[]{0, 0, 0, 10, 0, 0})));
        return new GltfModel(ResourceLocation.fromNamespaceAndPath("test", "model"), List.of(), Map.of(), List.of(node),
                List.of(new GltfScene("Scene", new int[]{0})), 0, List.of(animation), List.of());
    }

    @Test
    void animatingAParentUpdatesDescendantsWithoutChangingUnrelatedNodes() {
        var root = new GltfNode("Arm", -1, new int[]{1}, -1, -1, null,
                new Vector3f(), new Quaternionf(), new Vector3f(1), new float[0]);
        var child = new GltfNode("Hand", 0, new int[0], -1, -1, null,
                new Vector3f(3, 0, 0), new Quaternionf(), new Vector3f(1), new float[0]);
        var fixed = new GltfNode("Body", -1, new int[0], -1, -1, null,
                new Vector3f(1, 0, 0), new Quaternionf(), new Vector3f(1), new float[0]);
        var move = new GltfAnimation("Move", 1, List.of(new GltfAnimation.Channel(0,
                GltfAnimation.Path.TRANSLATION, 3, GltfAnimation.Interpolation.LINEAR,
                new float[]{0, 1}, new float[]{0, 0, 0, 4, 0, 0})));
        var offsets = new GltfNodeRotationOffsets();
        try (var model = new GltfModel(ResourceLocation.fromNamespaceAndPath("test", "child"), List.of(), Map.of(),
                List.of(root, child, fixed), List.of(new GltfScene("a", new int[]{0, 2})), 0, List.of(move), List.of())) {
            var rest = model.renderState(null, 0, null, offsets);
            var animated = model.renderState("Move", 0.5F, null, offsets);
            assertEquals(5, animated.transforms()[1].m30());
            assertEquals(3, rest.transforms()[1].m30());
            assertSame(rest.transforms()[2], animated.transforms()[2]);
            offsets.set(0, new Quaternionf().rotateZ((float) Math.PI));
            assertEquals(-3, model.renderState(null, 0, null, offsets).transforms()[1].m30(), 0.0001F);
            assertEquals(3, rest.transforms()[1].m30());
        }
    }

    @Test
    void sharesExactAnimationStatesWithoutQuantizingTime() {
        GltfModel model = model();
        GltfNodeRotationOffsets offsets = new GltfNodeRotationOffsets();
        GltfRenderState first = model.renderState("Move", 2, null, offsets);
        assertSame(first, model.renderState("Move", 2, null, new GltfNodeRotationOffsets()));
        assertNotSame(first, model.renderState("Move", 2.001F, null, offsets));
        assertEquals(2, first.transforms()[0].m30(), 0.00001F);
    }

    @Test
    void invalidatesAfterLiveNodeChangesAndEvictsOldPoses() {
        GltfModel model = model();
        GltfNodeRotationOffsets offsets = new GltfNodeRotationOffsets().set("Root", new Quaternionf());
        GltfRenderState first = model.renderState("Move", 2, null, offsets);
        offsets.set("Root", new Quaternionf().rotateY(1));
        assertNotSame(first, model.renderState("Move", 2, null, offsets));
        GltfRenderState recent = model.renderState("Move", 3, null, offsets);
        GltfFrame.begin();
        GltfFrame.begin();
        for (int index = 0; index <= ModMetadata.POSE_CACHE_ENTRIES; index++) {
            model.renderState("Move", 20 + index, null, offsets);
        }
        assertNotSame(recent, model.renderState("Move", 3, null, offsets));
        model.close();
        assertNotSame(first, model.renderState("Move", 2, null, offsets));
    }

    @Test
    void aCrowdKeepsEveryPoseUntilTheNextFrame() {
        try (GltfModel model = model()) {
            var offsets = new GltfNodeRotationOffsets();
            var poses = new java.util.ArrayList<GltfRenderState>();
            for (int entity = 0; entity < 60; entity++) poses.add(model.renderState("Move", entity / 10F, null, offsets));
            for (int entity = 0; entity < 60; entity++) {
                assertSame(poses.get(entity), model.renderState("Move", entity / 10F, null, offsets), "Later passes repeat every pose");
            }
        }
    }

    @Test
    void aNewPoseDoesNotPushOutThePosesOfTheLastFrame() {
        try (GltfModel model = model()) {
            var offsets = new GltfNodeRotationOffsets();
            var far = new java.util.ArrayList<GltfRenderState>();
            for (int copy = 0; copy < 40; copy++) far.add(model.renderState("Move", copy / 10F, null, offsets));
            GltfFrame.begin();
            model.renderState("Move", 9.75F, null, offsets);
            for (int copy = 0; copy < 40; copy++) assertSame(far.get(copy), model.renderState("Move", copy / 10F, null, offsets));
        }
    }

    @Test
    void equalHeadRotationsShareAPose() {
        try (GltfModel model = model()) {
            var first = new GltfNodeRotationOffsets().set("Root", new Quaternionf().rotateY(0.4F));
            var state = model.renderState("Move", 2, null, first);
            long revision = first.revision();
            first.set("Root", new Quaternionf().rotateY(0.4F));
            org.junit.jupiter.api.Assertions.assertEquals(revision, first.revision());
            assertSame(state, model.renderState("Move", 2, null, new GltfNodeRotationOffsets().set("Root", new Quaternionf().rotateY(0.4F))));
            first.set("Root", new Quaternionf().rotateY(0.5F));
            assertNotSame(state, model.renderState("Move", 2, null, first));
            first.set("Root", new Quaternionf().rotateY(0.4F));
            assertSame(state, model.renderState("Move", 2, null, first));
        }
    }

    @Test
    void distantSamplesReuseTheSamePoseWithoutChangingNearbyAnimation() {
        GltfAnimationLod lod = new GltfAnimationLod(24, 10);
        GltfRenderOptions first = GltfRenderOptions.DEFAULT.withAnimation("Move", 2.01F);
        GltfRenderOptions second = first.withAnimation("Move", 2.09F);
        GltfRenderOptions third = first.withAnimation("Move", 2.1F);
        assertSame(first, lod.sample(first, 24));
        assertSame(third, lod.sample(third, 32));
        assertSame(GltfRenderOptions.DEFAULT, lod.sample(GltfRenderOptions.DEFAULT, 40));
        assertEquals(-0.1F, lod.sample(first.withAnimation("Move", -0.03F), 32).animationTimeSeconds());
        try (GltfModel model = model()) {
            GltfRenderState sampled = pose(model, lod.sample(first, 32));
            assertSame(sampled, pose(model, lod.sample(second, 32)));
            assertNotSame(sampled, pose(model, lod.sample(third, 32)));
            assertEquals(2.0F, sampled.transforms()[0].m30());
            assertEquals(2.01F, pose(model, lod.sample(first, 12)).transforms()[0].m30(), 0.00001F);
        }
    }

    @Test
    void everyMeshOfASkinSharesItsJointsWhereverItsNodeIs() {
        GltfPrimitive first = skinnedPrimitive(0, 0);
        GltfPrimitive sameNode = skinnedPrimitive(0, 0);
        GltfPrimitive otherNode = skinnedPrimitive(1, 0);
        GltfPrimitive otherSkin = skinnedPrimitive(0, 1);
        GltfPrimitive spread = skinnedPrimitive(1, 0, List.of(new Matrix4f().translation(0, 4, 0)));
        List<GltfNode> nodes = List.of(root("Mesh A", 3), root("Mesh B", 8), root("Joint", 11));
        List<GltfSkin> skins = List.of(new GltfSkin("A", new int[]{2}, List.of(new Matrix4f())),
                new GltfSkin("B", new int[]{2}, List.of(new Matrix4f().translation(1, 0, 0))));
        try (GltfModel model = new GltfModel(ResourceLocation.fromNamespaceAndPath("test", "rig"),
                List.of(first, sameNode, otherNode, otherSkin, spread), Map.of(), nodes,
                List.of(new GltfScene("Scene", new int[]{0, 1, 2})), 0, List.of(), skins)) {
            GltfRenderState state = pose(model, GltfRenderOptions.DEFAULT);
            float[] palette = model.skinMatrices(first, state);
            assertSame(palette, model.skinMatrices(sameNode, state));
            assertEquals(11.0F, palette[12]);
            assertSame(palette, model.skinMatrices(otherNode, state));
            assertEquals(0.0F, GltfModel.place(otherNode, state).m30());
            assertEquals(12.0F, model.skinMatrices(otherSkin, state)[12]);
            assertEquals(3.0F, model.skinMatrices(spread, state)[12]);
            assertEquals(8.0F, GltfModel.place(spread, state).m30());
            GltfNodeRotationOffsets rotations = new GltfNodeRotationOffsets().set("Joint", new Quaternionf().rotateX(1));
            assertNotSame(palette, model.skinMatrices(first, pose(model,
                    GltfRenderOptions.DEFAULT.withNodeRotationOffsets(rotations))));
        }
    }

    private static GltfRenderState pose(GltfModel model, GltfRenderOptions options) {
        return model.renderState(options.animation(), options.animationTimeSeconds(), options.scene(),
                options.nodeRotationOffsets());
    }

    private static GltfNode root(String name, int x) {
        return new GltfNode(name, -1, new int[0], -1, -1, null, new Vector3f(x, 0, 0),
                new Quaternionf(), new Vector3f(1), new float[0]);
    }

    private static GltfPrimitive skinnedPrimitive(int node, int skin) {
        return skinnedPrimitive(node, skin, List.of());
    }

    private static GltfPrimitive skinnedPrimitive(int node, int skin, List<Matrix4f> instances) {
        return new GltfPrimitive(new float[3], new float[3], new float[2], new float[2],
                new float[]{1, 1, 1, 1}, new float[4], new float[]{1, 0, 0, 0}, new float[0][], new float[0][],
                new int[]{0, 0, 0}, new GltfMaterial(null, null, null, null, null,
                1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, GltfMaterial.AlphaMode.OPAQUE, 0.5F, false, false),
                new Matrix4f(), node, skin, instances);
    }
}
