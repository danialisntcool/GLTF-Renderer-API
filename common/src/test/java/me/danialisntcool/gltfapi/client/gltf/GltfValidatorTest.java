package me.danialisntcool.gltfapi.client.gltf;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.danialisntcool.gltfapi.api.client.GltfValidationReport;
import me.danialisntcool.gltfapi.api.client.GltfValidationReport.Severity;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class GltfValidatorTest {
    @TempDir
    Path pack;

    private static GltfFixture fixture() {
        var fixture = new GltfFixture();
        int texture = fixture.texture(2, 2, -1);
        return fixture.quad(fixture.material("{\"name\":\"Paint\",\"pbrMetallicRoughness\":{\"baseColorTexture\":{\"index\":" + texture + "}}}"));
    }

    private GltfValidationReport report(String name, String gameFailure) {
        try (var resources = new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(TestPlatform.pack("test", pack)))) {
            return GltfValidator.validate(resources, ResourceLocation.fromNamespaceAndPath("test", "models/gltf/" + name), gameFailure,
                    new GltfTextureDecoder.Limits(4096, 0));
        }
    }

    private GltfValidationReport check(String json) throws IOException {
        Path file = pack.resolve("assets/test/models/gltf/m.gltf");
        Files.createDirectories(file.getParent());
        Files.writeString(file, json);
        return report("m.gltf", null);
    }

    private GltfValidationReport check(GltfFixture fixture, Consumer<JsonObject> change) throws IOException {
        JsonObject root = JsonParser.parseString(fixture.json()).getAsJsonObject();
        change.accept(root);
        return check(root.toString());
    }

    private GltfValidationReport check(Consumer<JsonObject> change) throws IOException {
        return check(fixture(), change);
    }

    private static JsonObject item(JsonObject root, String list, int index) {
        return root.getAsJsonArray(list).get(index).getAsJsonObject();
    }

    private static void expect(GltfValidationReport report, Severity severity, String path) {
        assertTrue(report.issues().stream().anyMatch(issue -> issue.severity() == severity && issue.path().equals(path)),
                () -> "No " + severity + " at " + path + " in\n" + report.text());
        if (severity == Severity.ERROR) assertEquals(path.startsWith("/images"), report.loads(), report::text);
    }

    @Test
    void decodesOnlyImagesThatTheModelUses() throws IOException {
        byte[] damaged = GltfFixture.png(64, 64, 0x10203040, -1, 7);
        java.util.Arrays.fill(damaged, 41, damaged.length, (byte) 0);
        String broken = "data:image/png;base64," + Base64.getEncoder().encodeToString(damaged);
        var report = check(root -> item(root, "images", 0).addProperty("uri", broken));
        expect(report, Severity.ERROR, "/images/0");
        report = check(root -> {
            JsonObject unused = new JsonObject();
            unused.addProperty("uri", "nothing_reads_this.webp");
            root.getAsJsonArray("images").add(unused);
        });
        assertEquals(0, report.count(Severity.ERROR), report::text);
        report = check(root -> item(root, "images", 0).addProperty("uri", "data:image/png;base64,"
                + Base64.getEncoder().encodeToString(GltfFixture.png(4097, 1, -1))));
        expect(report, Severity.ERROR, "/images/0");
        assertTrue(report.text().contains("4096"), report::text);
    }

    @Test
    void reportsIgnoredPartsAsWarnings() throws IOException {
        var pointer = fixture();
        int times = pointer.accessor(5126, "SCALAR", 0, 1), moves = pointer.accessor(5126, "VEC3", 0, 0, 0, 1, 0, 0);
        pointer.extra("\"animations\":[{\"samplers\":[{\"input\":" + times + ",\"output\":" + moves
                + "}],\"channels\":[{\"sampler\":0,\"target\":{\"path\":\"pointer\"}}]}]");
        var report = check(pointer, root -> {});
        expect(report, Severity.WARNING, "/animations/0/channels/0/target");
        assertTrue(report.loads(), report::text);
        report = check(root -> root.getAsJsonArray("meshes").get(0).getAsJsonObject().getAsJsonArray("primitives")
                .add(JsonParser.parseString("{\"mode\":1,\"attributes\":{\"POSITION\":0}}")));
        expect(report, Severity.WARNING, "/meshes/0/primitives/1/mode");
        assertTrue(report.loads(), report::text);
    }

    @Test
    void aCleanModelHasNothingToReport() throws IOException {
        var report = check(root -> {
            item(root, "accessors", 0).add("min", JsonParser.parseString("[-1,-1,0]"));
            item(root, "accessors", 0).add("max", JsonParser.parseString("[1,1,0]"));
        });
        assertTrue(report.loads(), report::text);
        assertEquals(0, report.issues().size(), report::text);
    }

    @Test
    void reportsEveryBrokenReferenceWithItsPath() throws IOException {
        var report = check(root -> {
            item(root, "nodes", 0).addProperty("mesh", 9);
            item(root, "materials", 0).getAsJsonObject("pbrMetallicRoughness").getAsJsonObject("baseColorTexture").addProperty("index", 7);
            item(root, "bufferViews", 1).addProperty("byteLength", 1 << 20);
            item(root, "textures", 0).addProperty("source", 3);
        });
        for (String path : List.of("/nodes/0/mesh", "/materials/0/pbrMetallicRoughness/baseColorTexture/index",
                "/bufferViews/1/byteLength", "/textures/0/source")) {
            expect(report, Severity.ERROR, path);
        }
        assertTrue(report.issues().stream().filter(issue -> issue.severity() == Severity.ERROR).noneMatch(issue -> issue.fix().isBlank()));
    }

    @Test
    void readsGeometryDataAndNamesTheElement() throws IOException {
        var badIndex = new GltfFixture();
        int position = badIndex.accessor(5126, "VEC3", 0, 0, 0, 1, 0, 0, 0, 1, 0);
        int indices = badIndex.accessor(5125, "SCALAR", 0, 1, 5);
        var report = check(badIndex.primitive("\"POSITION\":" + position, indices, badIndex.material("{}")), root -> {});
        expect(report, Severity.ERROR, "/meshes/0/primitives/0/indices");
        assertTrue(report.text().contains("vertex 5 of 3"), report::text);

        var notANumber = new GltfFixture();
        position = notANumber.accessor(5126, "VEC3", 0, 0, 0, Float.NaN, 0, 0, 0, 1, 0);
        indices = notANumber.accessor(5125, "SCALAR", 0, 1, 2);
        report = check(notANumber.primitive("\"POSITION\":" + position, indices, notANumber.material("{}")), root -> {});
        expect(report, Severity.ERROR, "/accessors/0");
        assertTrue(report.text().contains("Element 1"), report::text);
    }

    @Test
    void explainsUnsupportedExtensions() throws IOException {
        var optional = check(root -> root.add("extensionsUsed", JsonParser.parseString("[\"KHR_lights_punctual\"]")));
        expect(optional, Severity.WARNING, "/extensionsUsed/0");
        assertTrue(optional.loads());
        var required = check(root -> {
            root.add("extensionsUsed", JsonParser.parseString("[\"KHR_materials_pbrSpecularGlossiness\"]"));
            root.add("extensionsRequired", JsonParser.parseString("[\"KHR_materials_pbrSpecularGlossiness\"]"));
        });
        expect(required, Severity.ERROR, "/extensionsRequired/0");
        assertTrue(required.text().contains("metallic-roughness"));
        expect(check(root -> item(root, "materials", 0).add("extensions", JsonParser.parseString("{\"KHR_materials_ior\":{\"ior\":1.3}}"))),
                Severity.WARNING, "/materials/0/extensions/KHR_materials_ior");
    }

    @Test
    void findsMissingAndUnusableFiles() throws IOException {
        expect(check(root -> item(root, "images", 0).addProperty("uri", "gone.png")), Severity.ERROR, "/images/0/uri");
        expect(check(root -> item(root, "images", 0).addProperty("uri", "Upper Case.png")), Severity.ERROR, "/images/0/uri");
        String webp = Base64.getEncoder().encodeToString("RIFF1234WEBPVP8 ....".getBytes(StandardCharsets.US_ASCII));
        var report = check(root -> item(root, "images", 0).addProperty("uri", "data:image/webp;base64," + webp));
        assertTrue(report.issues().stream().anyMatch(issue -> issue.path().equals("/images/0") && issue.message().contains("WebP")), report::text);
        report = report("missing.gltf", null);
        assertFalse(report.loads());
        assertTrue(report.text().contains("assets/test/models/gltf/missing.gltf"));
    }

    @Test
    void survivesDamagedDocuments() throws IOException {
        for (String content : new String[]{"", "{", "[]", "{\"asset\":5}", "{\"asset\":{\"version\":\"2.0\"},\"nodes\":{}}",
                "{\"asset\":{\"version\":\"2.0\"},\"meshes\":[7],\"nodes\":[{\"children\":[0]}]}"}) {
            var report = check(content);
            assertFalse(report.loads(), content);
            assertTrue(report.count(Severity.ERROR) > 0, content);
        }
    }

    @Test
    void checksAnimationsSkinsAndHierarchy() throws IOException {
        var animated = fixture();
        int times = animated.accessor(5126, "SCALAR", 0, 1, 1);
        int moves = animated.accessor(5126, "VEC3", 0, 0, 0, 1, 0, 0, 2, 0, 0);
        animated.extra("\"animations\":[{\"samplers\":[{\"input\":" + times + ",\"output\":" + moves
                + "}],\"channels\":[{\"sampler\":0,\"target\":{\"path\":\"translation\"}}]}]");
        var report = check(animated, root -> {});
        expect(report, Severity.WARNING, "/animations/0/samplers/0/input");
        expect(report, Severity.WARNING, "/animations/0/channels/0/target");
        assertTrue(report.loads());
        var backwards = fixture();
        times = backwards.accessor(5126, "SCALAR", 0, 1, 1, 0.5F);
        moves = backwards.accessor(5126, "VEC3", 0, 0, 0, 1, 0, 0, 2, 0, 0, 3, 0, 0);
        backwards.extra("\"animations\":[{\"samplers\":[{\"input\":" + times + ",\"output\":" + moves
                + "}],\"channels\":[{\"sampler\":0,\"target\":{\"node\":0,\"path\":\"translation\"}}]}]");
        expect(check(backwards, root -> {}), Severity.ERROR, "/animations/0/samplers/0/input");
        expect(check(root -> {
            item(root, "nodes", 0).addProperty("skin", 0);
            root.add("skins", JsonParser.parseString("[{\"joints\":[0]}]"));
        }), Severity.WARNING, "/meshes/0/primitives/0/attributes");
        report = check(root -> root.add("nodes", JsonParser.parseString("[{\"children\":[1]},{\"children\":[0]}]")));
        assertTrue(report.text().contains("its own ancestor"), report::text);
    }

    @Test
    void limitsRepeatedIssuesAndReportsGameFailures() throws IOException {
        var report = check(root -> {
            JsonArray nodes = new JsonArray();
            for (int index = 0; index < 500; index++) nodes.add(JsonParser.parseString("{\"mesh\":" + (index + 5) + "}"));
            root.add("nodes", nodes);
        });
        assertTrue(report.issues().size() < 30 && report.omitted() > 400, report.issues().size() + " issues, " + report.omitted() + " omitted");
        assertTrue(check(root -> {}).loads());
        assertFalse(report("m.gltf", "Texture is too large").loads());
        assertTrue(report("m.gltf", "Texture is too large").text().contains("Texture is too large"));
    }
}
