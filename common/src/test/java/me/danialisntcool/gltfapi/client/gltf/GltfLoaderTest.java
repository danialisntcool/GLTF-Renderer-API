package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.api.client.GltfAnimationController;
import me.danialisntcool.gltfapi.api.client.GltfAnimationMask;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.util.meshoptimizer.MeshOptimizer;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.Base64;

import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class GltfLoaderTest {
    private static final int JSON = 0x4E4F534A;
    private static final int BIN = 0x004E4942;

    @TempDir
    Path pack;

    @Test
    void preservesBinaryBytesInPercentEncodedDataUris() throws IOException {
        ByteBuffer positions = ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN);
        for (float coordinate : new float[]{1, 0, 0, 0, 1, 0, 0, 0, 1}) {
            positions.putFloat(coordinate);
        }
        String encoded = HexFormat.of().withPrefix("%").formatHex(positions.array());
        write("triangle.gltf", """
                {
                  "asset": {"version": "2.0"},
                  "buffers": [{"byteLength": 36, "uri": "data:application/octet-stream,%s"}],
                  "bufferViews": [{"buffer": 0, "byteLength": 36}],
                  "accessors": [{"bufferView": 0, "componentType": 5126, "count": 3, "type": "VEC3"}],
                  "meshes": [{"primitives": [{"attributes": {"POSITION": 0}}]}],
                  "nodes": [{"mesh": 0}]
                }
                """.formatted(encoded).getBytes(StandardCharsets.UTF_8));
        try (var resources = openPack(); var model = load(resources, "triangle.gltf")) {
            assertEquals(1.0f, model.primitives().get(0).positions()[0]);
            assertEquals(1, model.statistics().triangles());
        }
    }

    @Test
    void skipsUnknownGlbChunksAfterJson() throws IOException {
        write("extra.glb", glb(JSON, 0x12345678));
        try (var resources = openPack(); var model = load(resources, "extra.glb")) {
            assertEquals(List.of("Default"), model.sceneNames());
        }
    }

    @Test
    void rejectsGlbWithChunksBeforeJson() throws IOException {
        write("reordered.glb", glb(BIN, JSON));
        try (var resources = openPack()) {
            assertThrows(GltfLoadException.class, () -> load(resources, "reordered.glb"));
        }
    }

    @Test
    void decodesRequiredMeshoptWithAnUnbackedBuffer() throws IOException {
        try {
            assumeTrue(MeshOptimizer.meshopt_encodeVertexBufferBound(3, 12) > 0);
        } catch (LinkageError unavailable) {
            assumeTrue(false, "Meshoptimizer native library is unavailable");
        }
        String compressed = "oAAAATAAAAD/ATAAAAB9AAABPAAAAP//ATwAAAB+fQAAAQwAAAD/AQwAAAB+"
                + "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAIA/AAAAAAAAAAA=";
        writeModel("meshopt.gltf", """
                {"asset":{"version":"2.0"},
                 "extensionsUsed":["EXT_meshopt_compression"],"extensionsRequired":["EXT_meshopt_compression"],
                 "buffers":[{"byteLength":77,"uri":"data:application/octet-stream;base64,%s"},
                            {"byteLength":36}],
                 "bufferViews":[{"buffer":1,"byteLength":36,"byteStride":12,
                    "extensions":{"EXT_meshopt_compression":
                      {"buffer":0,"byteLength":77,"byteStride":12,"count":3,"mode":"ATTRIBUTES"}}}],
                 "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
                 "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],
                 "nodes":[{"mesh":0}]}
                """.formatted(compressed));
        try (var resources = openPack(); var model = load(resources, "meshopt.gltf")) {
            assertEquals(1.0f, model.primitives().get(0).positions()[0]);
            assertEquals(1, model.statistics().triangles());
        }
    }

    @Test
    void loadsUncompressedFallbackIfOptionalMeshoptFails() throws IOException {
        var data = triangleBytes(36);
        String fallback = Base64.getEncoder().encodeToString(data.array());
        writeModel("fallback.gltf", """
                {"asset":{"version":"2.0"},"extensionsUsed":["EXT_meshopt_compression"],
                 "buffers":[{"byteLength":1,"uri":"data:application/octet-stream;base64,AA=="},
                            {"byteLength":36,"uri":"data:application/octet-stream;base64,%s"}],
                 "bufferViews":[{"buffer":1,"byteLength":36,"byteStride":12,
                    "extensions":{"EXT_meshopt_compression":
                      {"buffer":0,"byteLength":1,"byteStride":12,"count":3,"mode":"ATTRIBUTES"}}}],
                 "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
                 "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],
                 "nodes":[{"mesh":0}]}
                """.formatted(fallback));
        try (var resources = openPack(); var model = load(resources, "fallback.gltf")) {
            assertEquals(1.0f, model.primitives().get(0).positions()[0]);
            assertEquals(1, model.statistics().triangles());
        }
    }

    @Test
    void rejectsOutOfRangeSkinJointBeforeTheModelIsCreated() throws IOException {
        var data = triangleBytes(96);
        data.put(new byte[]{2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0});
        for (int vertex = 0; vertex < 3; vertex++) {
            data.putFloat(1).putFloat(0).putFloat(0).putFloat(0);
        }
        writeModel("skin.gltf", """
                {"asset":{"version":"2.0"},
                 "buffers":[{"byteLength":96,"uri":"data:application/octet-stream;base64,%s"}],
                 "bufferViews":[{"buffer":0,"byteLength":36},{"buffer":0,"byteOffset":36,"byteLength":12},
                                {"buffer":0,"byteOffset":48,"byteLength":48}],
                 "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},
                              {"bufferView":1,"componentType":5121,"count":3,"type":"VEC4"},
                              {"bufferView":2,"componentType":5126,"count":3,"type":"VEC4"}],
                 "meshes":[{"primitives":[{"attributes":{"POSITION":0,"JOINTS_0":1,"WEIGHTS_0":2}}]}],
                 "nodes":[{"mesh":0,"skin":0},{}],"skins":[{"joints":[1]}]}
                """.formatted(Base64.getEncoder().encodeToString(data.array())));
        try (var resources = openPack()) {
            assertTrue(assertThrows(GltfLoadException.class, () -> load(resources, "skin.gltf"))
                    .getMessage().contains("JOINTS_0"));
        }
    }

    @Test
    void loadsTheBundledStaticAndAnimatedModels() {
        var source = TestPlatform.pack("bundled", Path.of(System.getProperty("gltf.test.sources", "../common/src/main"), "resources"));
        try (var resources = new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(source));
             var block = GltfLoader.load(resources, ResourceLocation.fromNamespaceAndPath(
                     "gltf_renderer_api", "models/gltf/test_static_tetrahedron.gltf"));
             var entity = GltfLoader.load(resources, ResourceLocation.fromNamespaceAndPath(
                     "gltf_renderer_api", "models/gltf/test_character/scene.gltf"))) {
            assertTrue(block.statistics().triangles() > 0);
            assertTrue(entity.statistics().triangles() > 0);
            var clips = entity.animationClips();
            assertTrue(clips.get("Walk").keyframeCount() > 1);
            var controller = new GltfAnimationController(clips);
            controller.layer("body").state("walk", "Walk", GltfAnimationController.Playback.LOOP)
                    .state("run", "Run", GltfAnimationController.Playback.LOOP).play("walk");
            controller.advance(0.25);
            var legacy = entity.renderState(GltfRenderOptions.DEFAULT.withAnimation("Walk", 0.25f));
            var advanced = entity.renderState(GltfRenderOptions.DEFAULT.withPose(controller.pose()));
            for (int i = 0; i < legacy.transforms().length; i++) {
                assertTrue(legacy.transforms()[i].equals(advanced.transforms()[i], 1e-5f));
            }
            controller.layer("body").play("run", 0.25);
            controller.layer("upper").state("idle", "Idle", GltfAnimationController.Playback.LOOP)
                    .mask(GltfAnimationMask.subtrees("Spine_02")).weight(0.5f).play("idle");
            controller.advance(0.125);
            var options = GltfRenderOptions.DEFAULT.withPose(controller.pose());
            GltfRenderState blended = entity.renderState(options);
            var bounds = entity.renderBounds(options);
            assertTrue(bounds.maximum().x > bounds.minimum().x);
            assertTrue(blended.bounds == bounds);
            for (var primitive : entity.primitives()) {
                if (primitive.skinIndex() >= 0) {
                    for (float value : entity.skinMatrices(primitive, blended)) assertTrue(Float.isFinite(value));
                }
            }
        }
    }

    @Test
    void repeatedMeshSharesBuffersButRetainsNodeTransformsAndBounds() throws IOException {
        writeModel("copies.gltf", """
                {"asset":{"version":"2.0"},
                 "buffers":[{"byteLength":36,"uri":"data:application/octet-stream;base64,%s"}],
                 "bufferViews":[{"buffer":0,"byteLength":36}],
                 "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
                 "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],
                 "nodes":[{"mesh":0},{"mesh":0,"translation":[10,0,0],"scale":[-2,1,1]}]}
                """.formatted(Base64.getEncoder().encodeToString(triangleBytes(36).array())));
        try (var resources = openPack(); var model = load(resources, "copies.gltf")) {
            var first = model.primitives().get(0);
            var second = model.primitives().get(1);
            assertTrue(first == second.geometryOwner());
            assertEquals(1, second.nodeIndex());
            assertEquals(10, second.transform().m30());
            assertEquals(0, model.statistics().minimum().x);
            assertEquals(10, model.statistics().maximum().x);
            assertEquals(2, model.statistics().triangles());
            assertEquals(120, model.statistics().gpuBytes());
        }
    }

    @Test
    void identicalTexturesShareOneReloadEntryAcrossModelFiles() throws IOException {
        String json = """
                {"asset":{"version":"2.0"},
                 "accessors":[{"componentType":5126,"count":3,"type":"VEC3"}],
                 "images":[{"uri":"data:image/png;base64,AA=="}],
                 "textures":[{"source":0}],
                 "materials":[{"normalTexture":{"index":0}}],
                 "meshes":[{"primitives":[{"material":0,"attributes":{"POSITION":0}}]}],
                 "nodes":[{"mesh":0}]}
                """;
        writeModel("first.gltf", json);
        writeModel("second.gltf", json);
        var catalog = new GltfTextureCatalog();
        try (var resources = openPack();
             var first = GltfLoader.load(resources, ResourceLocation.fromNamespaceAndPath("test", "models/gltf/first.gltf"), catalog);
             var second = GltfLoader.load(resources, ResourceLocation.fromNamespaceAndPath("test", "models/gltf/second.gltf"), catalog)) {
            var id = first.primitives().get(0).material().normalTexture().texture();
            assertEquals(id, second.primitives().get(0).material().normalTexture().texture());
            assertTrue(first.embeddedTextures().get(id) == second.embeddedTextures().get(id));
            first.discardEmbeddedTextureData();
            assertTrue(first.usesTexture(id) && second.usesTexture(id));
        }
    }

    @Test
    void resolvesOnlyUsedImagesAndSeparatesDifferentSamplerSettings() throws IOException {
        writeModel("textures.gltf", """
                {"asset":{"version":"2.0"},
                 "accessors":[{"componentType":5126,"count":3,"type":"VEC3"}],
                 "images":[{"uri":"unused.png"},{"uri":"data:image/png;base64,AA=="},{"uri":"missing.ktx2"}],
                 "samplers":[{"minFilter":9728}],
                 "textures":[{"source":0},{"source":1},{"source":1},{"source":1,"sampler":0},
                    {"source":1,"extensions":{"KHR_texture_basisu":{"source":2}}}],
                 "materials":[{"normalTexture":{"index":0}},{"normalTexture":{"index":1},
                   "occlusionTexture":{"index":2},"emissiveTexture":{"index":3},
                   "pbrMetallicRoughness":{"baseColorTexture":{"index":4}}}],
                 "meshes":[{"primitives":[{"material":1,"attributes":{"POSITION":0}}]}],
                 "nodes":[{"mesh":0}]}
                """);
        try (var resources = openPack(); var model = load(resources, "textures.gltf")) {
            var material = model.primitives().get(0).material();
            assertEquals(material.normalTexture().texture(), material.occlusionTexture().texture());
            var data = model.embeddedTextures().get(material.normalTexture().texture());
            var color = model.embeddedTextures().get(material.baseColorTexture().texture());
            assertTrue(color.color() && !data.color() && color.primary() == data.primary(), "Colour and data uses need their own GPU texture");
            assertEquals(3, model.embeddedTextures().size());
            assertEquals(9728, model.embeddedTextures().get(material.emissiveTexture().texture()).sampler().minFilter());
            assertTrue(!model.embeddedTextures().get(material.baseColorTexture().texture()).primary().ktx2());
        }
    }

    @Test
    void rejectsInvalidTransformsIndicesSamplersAndSceneRoots() throws IOException {
        for (String extra : List.of(
                "\"nodes\":[{\"mesh\":4294967295}]",
                "\"samplers\":[{\"minFilter\":9729.5}]",
                "\"samplers\":[{\"wrapT\":0}]",
                "\"nodes\":[{\"rotation\":[0,0,0,0]}]",
                "\"nodes\":[{\"translation\":[1e100,0,0]}]",
                "\"nodes\":[{\"children\":[1]},{}],\"scenes\":[{\"nodes\":[1]}]")) {
            writeModel("bad.gltf", "{\"asset\":{\"version\":\"2.0\"}," + extra + "}");
            try (var resources = openPack()) {
                assertThrows(GltfLoadException.class, () -> load(resources, "bad.gltf"));
            }
        }
    }

    @Test
    void keepsTheFirstOfTwoChannelsForTheSameProperty() throws IOException {
        var data = triangleBytes(48).putFloat(0).putFloat(1).putFloat(2);
        writeModel("duplicate.gltf", """
                {"asset":{"version":"2.0"},
                 "buffers":[{"byteLength":48,"uri":"data:application/octet-stream;base64,%s"}],
                 "bufferViews":[{"buffer":0,"byteLength":36},{"buffer":0,"byteOffset":36,"byteLength":12}],
                 "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},
                              {"bufferView":1,"componentType":5126,"count":3,"type":"SCALAR"}],
                 "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],
                 "nodes":[{"mesh":0}],
                 "animations":[{"samplers":[{"input":1,"output":0}],"channels":[
                     {"sampler":0,"target":{"node":0,"path":"translation"}},
                     {"sampler":0,"target":{"node":0,"path":"translation"}}]}]}
                """.formatted(Base64.getEncoder().encodeToString(data.array())));
        try (var resources = openPack()) {
            try (var model = load(resources, "duplicate.gltf")) {
                assertEquals(List.of("Animation 0"), model.animationNames());
                assertEquals(2, model.animationClips().get("Animation 0").durationSeconds());
            }
        }
    }

    @Test
    void rejectsNonFiniteBinaryPositions() throws IOException {
        String data = Base64.getEncoder().encodeToString(triangleBytes(36).putFloat(0, Float.NaN).array());
        writeModel("nan.gltf", """
                {"asset":{"version":"2.0"},
                 "buffers":[{"byteLength":36,"uri":"data:application/octet-stream;base64,%s"}],
                 "bufferViews":[{"buffer":0,"byteLength":36}],
                 "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
                 "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],
                 "nodes":[{"mesh":0}]}
                """.formatted(data));
        try (var resources = openPack()) {
            assertThrows(GltfLoadException.class, () -> load(resources, "nan.gltf"));
        }
    }

    @Test
    void loadsMaximumRigAndRejectsOversizedPalettesAndTargetCounts() throws IOException {
        writeModel("maximum.gltf", rig(256, 128));
        writeModel("overskin.gltf", rig(257, 128));
        writeModel("overmorph.gltf", rig(256, 129));
        try (var resources = openPack(); var model = load(resources, "maximum.gltf")) {
            var primitive = model.primitives().get(0);
            var state = model.renderState(GltfRenderOptions.DEFAULT);
            assertEquals(128, primitive.morphTargetCount());
            assertEquals(128, state.morphWeights()[0].length);
            assertEquals(256 * 16, model.skinMatrices(primitive, state).length);
            assertTrue(assertThrows(GltfLoadException.class, () -> load(resources, "overskin.gltf"))
                    .getMessage().contains("256 joints"));
            assertTrue(assertThrows(GltfLoadException.class, () -> load(resources, "overmorph.gltf"))
                    .getMessage().contains("128 morph targets"));
        }
    }

    private static String rig(int joints, int targets) {
        return """
                {"asset":{"version":"2.0"},
                 "accessors":[{"componentType":5126,"count":3,"type":"VEC3"},
                              {"componentType":5123,"count":3,"type":"VEC4"},
                              {"componentType":5126,"count":3,"type":"VEC4"}],
                 "meshes":[{"primitives":[{"attributes":{"POSITION":0,"JOINTS_0":1,"WEIGHTS_0":2},
                                          "targets":[%s]}]}],
                 "nodes":[{"mesh":0,"skin":0}%s],
                 "skins":[{"joints":%s}]}
                """.formatted(String.join(",", java.util.Collections.nCopies(targets, "{\"POSITION\":0}")),
                        ",{}".repeat(joints), java.util.stream.IntStream.rangeClosed(1, joints).boxed().toList());
    }

    private static ByteBuffer triangleBytes(int size) {
        ByteBuffer positions = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
        for (float coordinate : new float[]{1, 0, 0, 0, 1, 0, 0, 0, 1}) {
            positions.putFloat(coordinate);
        }
        return positions;
    }

    private void writeModel(String name, String json) throws IOException {
        write(name, json.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] glb(int... chunkTypes) {
        byte[] json = """
                {"asset":{"version":"2.0"}}
                """.strip().getBytes(StandardCharsets.UTF_8);
        int paddedLength = (json.length + 3) & ~3;
        ByteBuffer buffer = ByteBuffer.allocate(12 + chunkTypes.length * 8 + paddedLength)
                .order(ByteOrder.LITTLE_ENDIAN);
        buffer.putInt(0x46546C67).putInt(2).putInt(buffer.capacity());
        for (int type : chunkTypes) {
            buffer.putInt(type == JSON ? paddedLength : 0).putInt(type);
            if (type == JSON) {
                buffer.put(json);
                for (int padding = json.length; padding < paddedLength; padding++) buffer.put((byte) ' ');
            }
        }
        return buffer.array();
    }

    private void write(String name, byte[] content) throws IOException {
        Path models = Files.createDirectories(pack.resolve("assets/test/models/gltf"));
        Files.write(models.resolve(name), content);
    }

    private MultiPackResourceManager openPack() {
        return new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(TestPlatform.pack("test", pack)));
    }

    private static GltfModel load(MultiPackResourceManager resources, String name) {
        return GltfLoader.load(resources, ResourceLocation.fromNamespaceAndPath("test", "models/gltf/" + name));
    }
}
