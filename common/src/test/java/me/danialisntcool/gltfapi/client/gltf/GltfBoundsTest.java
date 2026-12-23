package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class GltfBoundsTest {
    @TempDir
    Path pack;

    private GltfModel load(GltfFixture fixture) throws IOException {
        fixture.write(pack, "m.gltf");
        try (var resources = new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(TestPlatform.pack("test", pack)))) {
            return GltfLoader.load(resources, ResourceLocation.fromNamespaceAndPath("test", "models/gltf/m.gltf"));
        }
    }

    // Two triangles, one on each joint. The joints carry the scale and the mesh node has an unrelated one.
    private static GltfFixture rig() {
        var fixture = new GltfFixture();
        int position = fixture.accessor(5126, "VEC3", 0, 0, 0, 100, 0, 0, 0, 100, 0, 0, 0, 200, 100, 0, 200, 0, 100, 200);
        int normal = fixture.accessor(5126, "VEC3", 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1);
        int joints = fixture.accessor(5125, "VEC4", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0);
        int weights = fixture.accessor(5126, "VEC4", 1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0);
        int indices = fixture.accessor(5125, "SCALAR", 0, 1, 2, 3, 4, 5);
        fixture.primitive("\"POSITION\":%d,\"NORMAL\":%d,\"JOINTS_0\":%d,\"WEIGHTS_0\":%d".formatted(position, normal, joints, weights),
                        indices, fixture.material("{}"))
                .node("{\"mesh\":0,\"skin\":0,\"scale\":[7,7,7]}")
                .node("{\"scale\":[0.01,0.01,0.01]}")
                .node("{\"scale\":[0.01,0.01,0.01],\"translation\":[0,0,5]}");
        int times = fixture.accessor(5126, "SCALAR", 0, 1), moves = fixture.accessor(5126, "VEC3", 0, 0, 5, 0, 20, 5);
        fixture.extra("\"skins\":[{\"joints\":[1,2]}],\"animations\":[{\"name\":\"Lift\",\"samplers\":[{\"input\":" + times + ",\"output\":" + moves
                + "}],\"channels\":[{\"sampler\":0,\"target\":{\"node\":2,\"path\":\"translation\"}}]}]");
        return fixture;
    }

    @Test
    void staticBoundsFollowJointsNotTheMeshNode() throws IOException {
        try (var model = load(rig())) {
            assertEquals(1, model.statistics().maximum().x, 1e-4f);
            assertEquals(7, model.statistics().maximum().z, 1e-4f);
            assertEquals(0, model.statistics().minimum().z, 1e-4f);
            var posed = model.renderBounds(GltfRenderOptions.DEFAULT);
            assertEquals(model.statistics().maximum().z, posed.maximum().z, 0.01f, "Both queries describe the same shape");
        }
    }

    @Test
    void posedBoundsStayTightAndContainEveryVertex() throws IOException {
        try (var model = load(rig())) {
            for (float time : new float[]{0, 0.5f, 0.999f}) {
                var options = GltfRenderOptions.DEFAULT.withAnimation("Lift", time);
                var state = model.renderState(options);
                var bounds = model.renderBounds(options);
                var primitive = model.primitives().get(0);
                float[] positions = GltfRenderer.deformedGeometry(model, state, primitive).positions();
                Matrix4f node = GltfModel.place(primitive, state);
                float low = Float.POSITIVE_INFINITY, high = Float.NEGATIVE_INFINITY;
                for (int vertex = 0; vertex < positions.length; vertex += 3) {
                    var point = node.transformPosition(new org.joml.Vector3f(positions[vertex], positions[vertex + 1], positions[vertex + 2]));
                    assertTrue(point.x >= bounds.minimum().x && point.x <= bounds.maximum().x && point.y >= bounds.minimum().y
                            && point.y <= bounds.maximum().y && point.z >= bounds.minimum().z && point.z <= bounds.maximum().z);
                    low = Math.min(low, point.z);
                    high = Math.max(high, point.z);
                }
                assertEquals(high - low, bounds.maximum().z - bounds.minimum().z, 0.01f, "One box per joint fits this rig exactly");
                float[] box = state.primitiveBounds(model, primitive);
                assertTrue(box[5] - box[2] <= high - low + 0.01f, "Part bounds must not span unrelated joints");
            }
        }
    }

    @Test
    void otherScenesDoNotWidenStaticBounds() throws IOException {
        var fixture = new GltfFixture();
        fixture.quad(fixture.material("{}")).node("{\"mesh\":0}").node("{\"mesh\":0,\"translation\":[500,0,0]}")
                .extra("\"scenes\":[{\"nodes\":[0]},{\"name\":\"Far\",\"nodes\":[1]}]");
        try (var model = load(fixture)) {
            assertEquals(1, model.statistics().maximum().x);
            assertEquals(501, model.renderBounds(GltfRenderOptions.DEFAULT.withScene("Far")).maximum().x, 0.01f);
        }
    }

    @Test
    void queriesFromOtherThreadsLeaveTheCachesAlone() throws Exception {
        try (var model = load(rig())) {
            var owner = GltfModel.class.getDeclaredField("owner");
            owner.setAccessible(true);
            owner.set(model, Thread.currentThread());
            var options = GltfRenderOptions.DEFAULT.withAnimation("Lift", 0.5f);
            var recent = GltfModel.class.getDeclaredField("recentRenderStates");
            recent.setAccessible(true);
            var socket = CompletableFuture.supplyAsync(() -> model.nodeTransform(2, options).orElseThrow()).get();
            CompletableFuture.supplyAsync(() -> model.renderBounds(options)).get();
            assertEquals(10, socket.m31(), 1e-4f);
            assertTrue(((java.util.Map<?, ?>) recent.get(model)).isEmpty());
            assertEquals(socket, model.nodeTransform(2, options).orElseThrow());
            assertEquals(1, ((java.util.Map<?, ?>) recent.get(model)).size());
        }
    }
}
