package me.danialisntcool.gltfapi.client.gltf;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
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
        var source = new PathPackResources("bundled", Path.of("src/main/resources"), false);
        try (var resources = new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(source));
             var block = GltfLoader.load(resources, ResourceLocation.fromNamespaceAndPath(
                     "gltf_renderer_api", "models/gltf/test_static_tetrahedron.gltf"));
             var entity = GltfLoader.load(resources, ResourceLocation.fromNamespaceAndPath(
                     "gltf_renderer_api", "models/gltf/test_character/scene.gltf"))) {
            assertTrue(block.statistics().triangles() > 0);
            assertTrue(entity.statistics().triangles() > 0);
            assertTrue(!entity.animationNames().isEmpty());
        }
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
        return new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(new PathPackResources("test", pack, false)));
    }

    private static GltfModel load(MultiPackResourceManager resources, String name) {
        return GltfLoader.load(resources, new ResourceLocation("test", "models/gltf/" + name));
    }
}
