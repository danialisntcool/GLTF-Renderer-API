package me.danialisntcool.gltfapi.client.gltf;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
