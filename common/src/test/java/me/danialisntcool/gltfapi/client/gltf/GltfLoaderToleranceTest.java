package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GltfLoaderToleranceTest {
    @TempDir
    Path pack;

    private GltfModel load(GltfFixture fixture) throws IOException {
        fixture.write(pack, "m.gltf");
        return load("m.gltf");
    }

    private GltfModel load(String name) {
        try (var resources = new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(TestPlatform.pack("test", pack)))) {
            return GltfLoader.load(resources, ResourceLocation.fromNamespaceAndPath("test", "models/gltf/" + name));
        }
    }

    private GltfModel loadJson(String json) throws IOException {
        Path file = pack.resolve("assets/test/models/gltf/raw.gltf");
        Files.createDirectories(file.getParent());
        Files.writeString(file, json);
        return load("raw.gltf");
    }

    @Test
    void ignoresAnimationChannelsWithoutAUsableTarget() throws IOException {
        var fixture = new GltfFixture();
        fixture.quad(fixture.material("{}"));
        int times = fixture.accessor(5126, "SCALAR", 0, 2), long_ = fixture.accessor(5126, "SCALAR", 0, 5);
        int moves = fixture.accessor(5126, "VEC3", 0, 0, 0, 4, 0, 0);
        fixture.extra("\"animations\":[{\"name\":\"Mixed\",\"samplers\":[{\"input\":%d,\"output\":%d},{\"input\":%d,\"output\":%d}],\"channels\":["
                .formatted(times, moves, long_, moves)
                + "{\"sampler\":0,\"target\":{\"node\":0,\"path\":\"translation\"}},"
                + "{\"sampler\":1,\"target\":{\"path\":\"translation\"}},"
                + "{\"sampler\":1,\"target\":{\"path\":\"pointer\",\"extensions\":{\"KHR_animation_pointer\":{\"pointer\":\"/materials/0\"}}}}]},"
                + "{\"name\":\"Pointers\",\"samplers\":[{\"input\":%d,\"output\":%d}],\"channels\":[{\"sampler\":0,\"target\":{\"path\":\"pointer\"}}]}]"
                .formatted(long_, moves));
        try (var model = load(fixture)) {
            assertEquals(List.of("Mixed", "Pointers"), model.animationNames());
            assertEquals(5, model.animationClips().get("Mixed").durationSeconds());
            assertEquals(5, model.animationClips().get("Pointers").durationSeconds());
            var state = model.renderState(GltfRenderOptions.DEFAULT.withAnimation("Mixed", 1));
            assertEquals(2, state.transforms()[0].m30(), 1e-6f);
            model.renderState(GltfRenderOptions.DEFAULT.withAnimation("Pointers", 1));
        }
    }

    @Test
    void unusableAnimationTracksAndSkinsNeverRemoveTheModel() throws IOException {
        var fixture = new GltfFixture();
        fixture.quad(fixture.material("{}"));
        int steps = fixture.accessor(5126, "SCALAR", 0, 1, 1, 2), moves = fixture.accessor(5126, "VEC3", 0, 0, 0, 2, 0, 0, 6, 0, 0, 8, 0, 0);
        int weights = fixture.accessor(5126, "SCALAR", 0, 0, 1, 1);
        fixture.node("{\"mesh\":0,\"skin\":0,\"weights\":[0.5]}").node("{\"matrix\":[1,0,0,0,0,1,0,0,0,0,1,0,3,0,0,1]}")
                .extra("\"skins\":[{\"joints\":[1]}],\"animations\":[{\"name\":\"Jump\",\"samplers\":[{\"input\":%d,\"output\":%d},{\"input\":%d,\"output\":%d}],\"channels\":["
                        .formatted(steps, moves, steps, weights)
                        + "{\"sampler\":0,\"target\":{\"node\":0,\"path\":\"translation\"}},{\"sampler\":0,\"target\":{\"node\":1,\"path\":\"translation\"}},"
                        + "{\"sampler\":1,\"target\":{\"node\":0,\"path\":\"weights\"}}]}]");
        try (var model = load(fixture)) {
            assertEquals(-1, model.primitives().get(0).skinIndex());
            assertEquals(1, model.renderState(GltfRenderOptions.DEFAULT.withAnimation("Jump", 0.5F)).transforms()[0].m30(), 1e-6F);
            assertEquals(6, model.renderState(GltfRenderOptions.DEFAULT.withAnimation("Jump", 1)).transforms()[0].m30(), 1e-6F);
            assertEquals(7, model.renderState(GltfRenderOptions.DEFAULT.withAnimation("Jump", 1.5F)).transforms()[0].m30(), 1e-6F);
            assertEquals(3, model.renderState(GltfRenderOptions.DEFAULT.withAnimation("Jump", 1)).transforms()[1].m30());
        }
    }

    @Test
    void missingImagesNeverRemoveTheModel() throws IOException {
        for (String uri : List.of("gone.png", "Upper.png", "with space.png", "data:image/png;base64,***")) {
            var fixture = new GltfFixture();
            fixture.texture(1, 1, -1);
            fixture.quad(fixture.material("{\"pbrMetallicRoughness\":{\"baseColorTexture\":{\"index\":0}},\"normalTexture\":{\"index\":0},"
                    + "\"occlusionTexture\":{\"index\":0},\"emissiveTexture\":{\"index\":0},\"emissiveFactor\":[1,1,1]}"));
            String json = fixture.json().replaceAll("\"uri\":\"data:image[^\"]*\"", "\"uri\":\"" + uri + "\"");
            try (var model = loadJson(json)) {
                var material = model.primitives().get(0).material();
                assertEquals(GltfMaterial.MISSING_TEXTURE, material.baseColorTexture().texture(), uri);
                assertNull(material.normalTexture());
                assertNull(material.occlusionTexture());
                assertNull(material.emissiveTexture());
                assertEquals(0, material.emissiveRed() + material.emissiveGreen() + material.emissiveBlue(), "A lost emission map must not light the whole part");
                assertTrue(model.embeddedTextures().isEmpty());
            }
        }
    }

    @Test
    void skipsPointAndLinePartsAndKeepsTheTriangles() throws IOException {
        var fixture = new GltfFixture();
        int position = fixture.accessor(5126, "VEC3", 0, 0, 0, 1, 0, 0);
        int indices = fixture.accessor(5125, "SCALAR", 0, 1);
        int material = fixture.material("{}");
        fixture.primitive("\"POSITION\":" + position, indices, material, ",\"mode\":1").quad(material);
        try (var model = load(fixture)) {
            assertEquals(1, model.primitives().size());
            assertEquals(2, model.statistics().triangles());
        }
        var lines = new GltfFixture();
        position = lines.accessor(5126, "VEC3", 0, 0, 0, 1, 0, 0);
        indices = lines.accessor(5125, "SCALAR", 0, 1);
        lines.primitive("\"POSITION\":" + position, indices, lines.material("{}"), ",\"mode\":0");
        try (var model = load(lines)) {
            assertEquals(0, model.primitives().size());
        }
    }

    @Test
    void generatesFlatNormalsWhenTheyAreMissing() throws IOException {
        var fixture = new GltfFixture();
        int position = fixture.accessor(5126, "VEC3", 0, 0, 0, 1, 0, 0, 1, 1, 0, 0, 1, 0, 0, 0, 1, 1, 0, 1);
        int uv = fixture.accessor(5126, "VEC2", 0, 0, 1, 0, 1, 1, 0, 1, 5, 5, 6, 5);
        int indices = fixture.accessor(5125, "SCALAR", 0, 1, 2, 0, 2, 3, 0, 4, 5, 0, 5, 1);
        fixture.primitive("\"POSITION\":%d,\"TEXCOORD_0\":%d".formatted(position, uv), indices, fixture.material("{}"));
        try (var model = load(fixture)) {
            var primitive = model.primitives().get(0);
            assertEquals(8, primitive.positions().length / 3, "Each flat quad keeps four corners");
            for (int triangle = 0; triangle < 4; triangle++) {
                int axis = triangle < 2 ? 2 : 1;
                for (int corner = 0; corner < 3; corner++) {
                    int vertex = primitive.indices()[triangle * 3 + corner];
                    assertEquals(1, Math.abs(primitive.normals()[vertex * 3 + axis]), 1e-6f);
                }
            }
            int moved = primitive.indices()[7];
            assertEquals(5, primitive.textureCoordinates()[moved * 2]);
            assertEquals(1, primitive.positions()[moved * 3 + 2]);
        }
    }

    @Test
    void keepsTheStrongestFourOfEightInfluences() throws IOException {
        var fixture = new GltfFixture();
        int position = fixture.accessor(5126, "VEC3", 0, 0, 0, 1, 0, 0, 0, 1, 0);
        int normal = fixture.accessor(5126, "VEC3", 0, 0, 1, 0, 0, 1, 0, 0, 1);
        int low = fixture.accessor(5125, "VEC4", 0, 1, 2, 3, 0, 1, 2, 3, 0, 1, 2, 3);
        int high = fixture.accessor(5125, "VEC4", 4, 5, 0, 0, 4, 5, 0, 0, 4, 5, 0, 0);
        float[] first = new float[12], second = new float[12];
        for (int vertex = 0; vertex < 3; vertex++) {
            System.arraycopy(new float[]{0.05f, 0.1f, 0.15f, 0.2f}, 0, first, vertex * 4, 4);
            System.arraycopy(new float[]{0.4f, 0.1f, 0, 0}, 0, second, vertex * 4, 4);
        }
        int weakly = fixture.accessor(5126, "VEC4", first), strongly = fixture.accessor(5126, "VEC4", second);
        int indices = fixture.accessor(5125, "SCALAR", 0, 1, 2);
        fixture.primitive("\"POSITION\":%d,\"NORMAL\":%d,\"JOINTS_0\":%d,\"JOINTS_1\":%d,\"WEIGHTS_0\":%d,\"WEIGHTS_1\":%d"
                .formatted(position, normal, low, high, weakly, strongly), indices, fixture.material("{}"))
                .node("{\"mesh\":0,\"skin\":0}");
        for (int joint = 0; joint < 6; joint++) fixture.node("{}");
        fixture.extra("\"skins\":[{\"joints\":[1,2,3,4,5,6]}]");
        try (var model = load(fixture)) {
            var primitive = model.primitives().get(0);
            float heaviest = 0, total = 0;
            var joints = new java.util.TreeSet<Integer>();
            for (int influence = 0; influence < 4; influence++) {
                heaviest = Math.max(heaviest, primitive.weights()[influence]);
                total += primitive.weights()[influence];
                joints.add((int) primitive.joints()[influence]);
            }
            assertEquals(1, total, 1e-6f);
            assertEquals(0.4f / 0.85f, heaviest, 1e-6f);
            assertTrue(joints.containsAll(List.of(2, 3, 4)), joints::toString);
        }
    }

    @Test
    void partsOfOneVertexPoolKeepOnlyTheirOwnVertices() throws IOException {
        var fixture = new GltfFixture();
        int position = fixture.accessor(5126, "VEC3", 0, 0, 0, 1, 0, 0, 0, 1, 0, 50, 0, 0, 51, 0, 0, 50, 1, 0);
        int normal = fixture.accessor(5126, "VEC3", 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1);
        String attributes = "\"POSITION\":%d,\"NORMAL\":%d".formatted(position, normal);
        fixture.primitive(attributes, fixture.accessor(5125, "SCALAR", 0, 1, 2), fixture.material("{}"));
        fixture.primitive(attributes, fixture.accessor(5125, "SCALAR", 3, 4, 5), fixture.material("{}"));
        try (var model = load(fixture)) {
            var second = model.primitives().get(1);
            assertEquals(9, second.positions().length);
            assertEquals(50, second.restBounds()[0], "Bounds must describe the part, not the shared pool");
            assertEquals(51, second.positions()[second.indices()[1] * 3]);
            assertEquals(6, model.statistics().vertices());
        }
    }

    @Test
    void identicalAttributesShareOneArray() throws IOException {
        var fixture = new GltfFixture();
        int position = fixture.accessor(5126, "VEC3", 0, 0, 0, 1, 0, 0, 0, 1, 0);
        int normal = fixture.accessor(5126, "VEC3", 0, 0, 1, 0, 0, 1, 0, 0, 1);
        int indices = fixture.accessor(5125, "SCALAR", 0, 1, 2);
        String attributes = "\"POSITION\":%d,\"NORMAL\":%d".formatted(position, normal);
        fixture.primitive(attributes, indices, fixture.material("{}")).primitive(attributes, indices, fixture.material("{}"));
        try (var model = load(fixture)) {
            assertSame(model.primitives().get(0).positions(), model.primitives().get(1).positions());
            assertFalse(model.primitives().get(0).hasColors());
            assertArrayEquals(new float[]{1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1}, model.primitives().get(0).colors());
        }
    }

    @Test
    void manySmallAccessorsCannotExceedTheModelBudget() throws IOException {
        int count = 16_000_000;
        StringBuilder accessors = new StringBuilder(), primitives = new StringBuilder();
        for (int index = 0; index < 8; index++) {
            accessors.append(index == 0 ? "" : ",").append("{\"componentType\":5126,\"count\":%d,\"type\":\"VEC3\"}".formatted(count + index * 3));
            primitives.append(index == 0 ? "" : ",").append("{\"attributes\":{\"POSITION\":").append(index).append("}}");
        }
        String json = "{\"asset\":{\"version\":\"2.0\"},\"accessors\":[" + accessors + "],\"meshes\":[{\"primitives\":[" + primitives
                + "]}],\"nodes\":[{\"mesh\":0}]}";
        var failure = assertThrows(GltfLoadException.class, () -> loadJson(json).close());
        assertTrue(failure.getMessage().contains("decoded"), failure::getMessage);
    }

    @Test
    void geometryOnlyLoadsNeedNoImages() throws IOException {
        var fixture = new GltfFixture();
        fixture.texture(1, 1, -1);
        fixture.quad(fixture.material("{\"pbrMetallicRoughness\":{\"baseColorTexture\":{\"index\":0}}}"));
        fixture.write(pack, "m.gltf");
        try (var resources = new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(TestPlatform.pack("test", pack)));
             var model = GltfLoader.loadGeometry(resources, ResourceLocation.fromNamespaceAndPath("test", "models/gltf/m.gltf"))) {
            assertTrue(model.embeddedTextures().isEmpty());
            assertNotNull(model.primitives().get(0).material().baseColorTexture());
        }
    }

    private static GltfFixture rigged(int matrices, String node) {
        var fixture = new GltfFixture();
        int position = fixture.accessor(5126, "VEC3", 0, 0, 0, 1, 0, 0, 0, 1, 0);
        int joints = fixture.accessor(5126, "VEC4", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        int weights = fixture.accessor(5126, "VEC4", 1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0);
        float[] identity = new float[matrices * 16];
        for (int matrix = 0; matrix < matrices; matrix++) for (int cell = 0; cell < 16; cell++) identity[matrix * 16 + cell] = cell % 5 == 0 ? 1 : 0;
        int binds = fixture.accessor(5126, "MAT4", identity);
        fixture.primitive("\"POSITION\":%d,\"JOINTS_0\":%d,\"WEIGHTS_0\":%d".formatted(position, joints, weights),
                fixture.accessor(5125, "SCALAR", 0, 1, 2), fixture.material("{}"));
        return fixture.node("{\"mesh\":0,\"skin\":0" + node + "}").node("{\"translation\":[0,0,3]}")
                .extra("\"skins\":[{\"joints\":[1],\"inverseBindMatrices\":%d}]".formatted(binds));
    }

    private GltfModel loadRig(int matrices, String node) throws IOException {
        // Joint indices have to be integers.
        String json = rigged(matrices, node).json();
        int accessor = json.indexOf("\"componentType\":5126,\"count\":3,\"type\":\"VEC4\"");
        return loadJson(json.substring(0, accessor) + "\"componentType\":5121" + json.substring(accessor + "\"componentType\":5126".length()));
    }

    @Test
    void acceptsMoreBindMatricesThanJoints() throws IOException {
        try (var model = loadRig(3, "")) {
            assertEquals(1, model.primitives().size());
        }
    }

    @Test
    void ignoresTheScaleOfASkinnedNode() throws IOException {
        try (var model = loadRig(1, ",\"scale\":[0,0,0]")) {
            var bounds = model.renderBounds(GltfRenderOptions.DEFAULT);
            assertEquals(3, bounds.minimum().z, 0.01F);
            assertEquals(1, bounds.maximum().x, 0.01F);
            assertEquals(3, model.statistics().minimum().z, 0.01F);
            assertEquals(1, model.statistics().maximum().x, 0.01F);
        }
    }

    @Test
    void countsEveryCopyOfTheSameImage() throws IOException {
        var fixture = new GltfFixture();
        fixture.quad(fixture.material("{}"));
        String json = fixture.json();
        int size = 100 << 20;
        Files.createDirectories(pack.resolve("assets/test/models/gltf"));
        try (var file = new java.io.RandomAccessFile(pack.resolve("assets/test/models/gltf/large.png").toFile(), "rw")) {
            file.setLength(size);
        }
        var images = new StringBuilder();
        var textures = new StringBuilder();
        var materials = new StringBuilder();
        for (int index = 0; index < 6; index++) {
            String comma = index == 0 ? "" : ",";
            images.append(comma).append("{\"uri\":\"large.png\"}");
            textures.append(comma).append("{\"source\":").append(index).append("}");
            materials.append(comma).append("{\"pbrMetallicRoughness\":{\"baseColorTexture\":{\"index\":").append(index).append("}}}");
        }
        String primitives = json.substring(json.indexOf("\"primitives\":[") + 14, json.indexOf("]}],\"nodes\""));
        var copies = new StringBuilder(primitives);
        for (int index = 1; index < 6; index++) copies.append(',').append(primitives.replace("\"material\":0", "\"material\":" + index));
        String large = json.replace("\"images\":[]", "\"images\":[" + images + "]").replace("\"textures\":[]", "\"textures\":[" + textures + "]")
                .replace("\"materials\":[{}]", "\"materials\":[" + materials + "]").replace(primitives, copies);
        try (var model = loadJson(large)) {
            long refused = model.primitives().stream().filter(part -> part.material().baseColorTexture().texture().equals(GltfMaterial.MISSING_TEXTURE)).count();
            assertEquals(1, refused, "Six copies of 100 MiB have to stop at the limit of 512 MiB");
            assertTrue(model.lostImages().get(0).contains("buffers and images"), model.lostImages().get(0));
        }
    }

    @Test
    void refusesMorphTargetsThatNeedTooMuchGpuMemory() throws IOException {
        int vertices = 1_000_000;
        String targets = String.join(",", java.util.Collections.nCopies(128, "{\"POSITION\":0}"));
        var failure = assertThrows(GltfLoadException.class, () -> loadJson("""
                {"asset":{"version":"2.0"},"accessors":[{"componentType":5126,"count":%d,"type":"VEC3"},{"componentType":5126,"count":%d,"type":"VEC3"}],
                 "meshes":[{"primitives":[{"attributes":{"POSITION":0,"NORMAL":1},"targets":[%s]}]}],"nodes":[{"mesh":0}],"scenes":[{"nodes":[0]}]}
                """.formatted(vertices - vertices % 3, vertices - vertices % 3, targets)).close());
        assertTrue(failure.getMessage().contains("morph targets"), failure.getMessage());
    }

    @Test
    void measuresTextureDetailFromTheNearestPoint() throws IOException {
        var fixture = new GltfFixture();
        fixture.quad(fixture.material("{}"), 40, false);
        try (var model = load(fixture)) {
            var state = model.renderState(GltfRenderOptions.DEFAULT);
            var view = new org.joml.Matrix4f().translation(38, 0, -2);
            assertEquals(4, GltfTextureStreaming.distanceSquared(model, state, model.primitives().get(0), view, 0), 0.01);
        }
        try (var model = loadRig(1, ",\"translation\":[0,0,90]")) {
            var state = model.renderState(GltfRenderOptions.DEFAULT);
            assertEquals(4, GltfTextureStreaming.distanceSquared(model, state, model.primitives().get(0), new org.joml.Matrix4f().translation(0, 0, -5), 0), 0.01);
        }
    }
}
