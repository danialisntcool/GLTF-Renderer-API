package me.danialisntcool.gltfapi.client.gltf;

import dev.fileformat.drako.AttributeType;
import dev.fileformat.drako.DataBuffer;
import dev.fileformat.drako.DataType;
import dev.fileformat.drako.PointAttribute;
import me.danialisntcool.gltfapi.api.client.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class GltfAuditRegressionTest {
    @TempDir
    Path pack;

    private GltfModel load(String json) throws IOException {
        Path file = pack.resolve("assets/test/models/gltf/m.gltf");
        Files.createDirectories(file.getParent());
        Files.writeString(file, json);
        try (var resources = new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(TestPlatform.pack("test", pack)))) {
            return GltfLoader.load(resources, ResourceLocation.fromNamespaceAndPath("test", "models/gltf/m.gltf"));
        }
    }

    @Test
    void dracoAttributesAreReadInTheirOwnDataType() {
        float[] expected = {1, 200, 3, 40};
        int[][] types = {{DataType.UINT8, 1}, {DataType.INT16, 2}, {DataType.UINT16, 2}, {DataType.INT32, 4}, {DataType.UINT32, 4}, {DataType.FLOAT32, 4}};
        for (int[] type : types) {
            ByteBuffer data = ByteBuffer.allocate(8 * type[1]).order(ByteOrder.LITTLE_ENDIAN);
            for (float value : new float[]{9, 9, 9, 9, 1, 200, 3, 40}) {
                if (type[0] == DataType.FLOAT32) data.putFloat(value);
                else if (type[1] == 1) data.put((byte) value);
                else if (type[1] == 2) data.putShort((short) value);
                else data.putInt((int) value);
            }
            var attribute = new PointAttribute(AttributeType.GENERIC, type[0], 4, false, 4 * type[1], 0, new DataBuffer(data.array()));
            float[] result = new float[4];
            GltfDraco.value(attribute, 1, ByteBuffer.wrap(attribute.getBuffer().getBuffer()).order(ByteOrder.LITTLE_ENDIAN), result);
            assertArrayEquals(expected, result, "Draco data type " + type[0]);
        }
        var signed = new PointAttribute(AttributeType.GENERIC, DataType.INT8, 1, false, 1, 0, new DataBuffer(new byte[]{-5}));
        float[] result = new float[1];
        GltfDraco.value(signed, 0, ByteBuffer.wrap(signed.getBuffer().getBuffer()), result);
        assertEquals(-5, result[0]);
    }

    @Test
    void skipsPartsWithoutPositionsAndTexturesWithoutImages() throws IOException {
        var fixture = new GltfFixture();
        int normal = fixture.accessor(5126, "VEC3", 0, 0, 1);
        fixture.primitive("\"NORMAL\":" + normal, fixture.accessor(5125, "SCALAR", 0, 0, 0), fixture.material("{}")).quad(0);
        try (var model = load(fixture.json().replace("\"textures\":[]", "\"textures\":[{}]")
                .replace("\"materials\":[{}]", "\"materials\":[{\"pbrMetallicRoughness\":{\"baseColorTexture\":{\"index\":0}}}]"))) {
            assertEquals(1, model.primitives().size());
            assertEquals(GltfMaterial.MISSING_TEXTURE, model.primitives().get(0).material().baseColorTexture().texture());
        }
    }

    @Test
    void repeatedAccessorsCannotAskForMoreVertexMemoryThanTheLimit() {
        String part = "{\"attributes\":{\"POSITION\":0,\"NORMAL\":0}}";
        var failure = assertThrows(GltfLoadException.class, () -> load("{\"asset\":{\"version\":\"2.0\"},\"accessors\":[{\"componentType\":5126,\"count\":600000,\"type\":\"VEC3\"}],"
                + "\"meshes\":[{\"primitives\":[" + String.join(",", java.util.Collections.nCopies(100, part)) + "]}],\"nodes\":[{\"mesh\":0}]}").close());
        assertTrue(failure.getMessage().contains("limit"), failure::getMessage);
    }

    @Test
    void namesTheProblemOfNewerMeshoptData() {
        var failure = assertThrows(GltfLoadException.class, () -> load("""
                {"asset":{"version":"2.0"},"extensionsUsed":["KHR_meshopt_compression"],"extensionsRequired":["KHR_meshopt_compression"],
                 "buffers":[{"byteLength":4,"uri":"data:application/octet-stream;base64,oQAAAA=="},{"byteLength":36}],
                 "bufferViews":[{"buffer":1,"byteLength":36,"byteStride":12,"extensions":{"KHR_meshopt_compression":
                    {"buffer":0,"byteLength":4,"byteStride":12,"count":3,"mode":"ATTRIBUTES"}}}],
                 "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],"meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],"nodes":[{"mesh":0}]}
                """).close());
        assertTrue(failure.getMessage().contains("newer Meshopt"), failure::getMessage);
    }

    @Test
    void coloursOutsideTheRangeAreClamped() throws IOException {
        var fixture = new GltfFixture();
        int position = fixture.accessor(5126, "VEC3", 0, 0, 0, 1, 0, 0, 0, 1, 0), color = fixture.accessor(5126, "VEC4", 1.2F, -0.5F, 0.5F, 1, 1, 1, 1, 1, 1, 1, 1, 1);
        fixture.primitive("\"POSITION\":%d,\"COLOR_0\":%d".formatted(position, color), fixture.accessor(5125, "SCALAR", 0, 1, 2), fixture.material("{}"));
        try (var model = load(fixture.json())) {
            assertArrayEquals(new float[]{1, 0, 0.5F, 1}, java.util.Arrays.copyOf(model.primitives().get(0).colors(), 4));
        }
    }

    @Test
    void controllersOfAModelThatFailedToLoadDoNotThrow() {
        var handle = GltfApi.model(ResourceLocation.fromNamespaceAndPath("test", "models/gltf/not_there.gltf"));
        var controller = GltfAnimationController.following(handle);
        var events = new ArrayList<String>();
        controller.layer("body").state("walk", "Walk", GltfAnimationController.Playback.LOOP).onEvent("walk", 0.5, () -> events.add("step"))
                .onKeyframe("walk", 1, () -> events.add("key")).play("walk");
        controller.advance(0.6);
        assertTrue(events.isEmpty());
        controller.refreshClips(Map.of("Walk", new GltfAnimationClip(1, 0, 0.25F, 1)));
        controller.layer("body").play("walk");
        controller.refreshClips(Map.of("Walk", new GltfAnimationClip(1, 0, 0.25F, 1)));
        assertThrows(IllegalArgumentException.class, () -> new GltfAnimationController(Map.of()).layer("body").state("walk", "Walk", GltfAnimationController.Playback.LOOP));
    }

    @Test
    void flatPartsKeepTheirNormals() {
        var normal = GltfInstances.normal(new Matrix4f().scale(1, 1, 0), new Matrix3f()).transform(new Vector3f(0, 0, 1));
        assertTrue(normal.isFinite() && normal.z > 0 && normal.x == 0 && normal.y == 0, normal::toString);
        var usual = new Matrix4f().rotateX(0.4F).scale(1, 2, 3);
        assertTrue(new Matrix3f(usual).invert().transpose().equals(GltfInstances.normal(usual, new Matrix3f()), 0));
    }

    @Test
    void equalMaterialsWithDifferentNamesStaySeparateInVariants() throws IOException {
        var fixture = new GltfFixture();
        String paint = "{\"name\":\"%s\",\"pbrMetallicRoughness\":{\"baseColorFactor\":[%s,0,0,1]}}";
        int base = fixture.material(paint.formatted("base", "1")), left = fixture.material(paint.formatted("left", "0.5")), right = fixture.material(paint.formatted("right", "0.5"));
        for (int target : new int[]{left, right}) {
            fixture.box(base);
            String mapping = ",\"extensions\":{\"KHR_materials_variants\":{\"mappings\":[{\"material\":" + target + ",\"variants\":[0]}]}}";
            fixture.variant(mapping);
            fixture.node("{\"mesh\":" + fixture.mesh() + "}");
        }
        fixture.extra("\"extensions\":{\"KHR_materials_variants\":{\"variants\":[{\"name\":\"painted\"}]}}");
        try (var model = load(fixture.json())) {
            assertTrue(model.primitives().size() == 2 && model.joinedParts().size() == 2);
        }
    }

    @Test
    void manyLooksInOneFrameKeepTheirParts() throws IOException {
        var fixture = new GltfFixture();
        fixture.box(fixture.material("{\"name\":\"skin\"}"));
        try (var model = load(fixture.json())) {
            var looks = new ArrayList<GltfRenderOptions>();
            for (int index = 0; index < 100; index++) looks.add(GltfRenderOptions.DEFAULT.withAppearance(
                    GltfAppearance.DEFAULT.material("skin", GltfMaterialOverride.NONE.tint(index / 100F, 1, 1, 1))));
            var first = looks.stream().map(look -> model.primitives(look).get(0)).toList();
            GltfFrame.begin();
            for (int index = 0; index < looks.size(); index++) assertSame(first.get(index), model.primitives(looks.get(index)).get(0));
        }
    }
}
