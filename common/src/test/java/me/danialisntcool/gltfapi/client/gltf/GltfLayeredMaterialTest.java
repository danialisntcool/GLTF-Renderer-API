package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.api.client.GltfAppearance;
import me.danialisntcool.gltfapi.api.client.GltfMaterialOverride;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class GltfLayeredMaterialTest {
    @TempDir
    Path pack;

    private GltfModel load(GltfFixture fixture, String name) throws IOException {
        fixture.write(pack, name);
        try (var resources = new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(TestPlatform.pack("test", pack)))) {
            return GltfLoader.load(resources, ResourceLocation.fromNamespaceAndPath("test", "models/gltf/" + name));
        }
    }

    private GltfMaterialExtensions extensions(String json, String... required) throws IOException {
        var fixture = new GltfFixture().require(required);
        int texture = fixture.texture(1, 1, -1);
        try (var model = load(fixture.quad(fixture.material("{\"extensions\":{" + json.replace("$T", "{\"index\":" + texture + "}") + "}}")), "m.gltf")) {
            return model.primitives().get(0).material().extensions();
        }
    }

    @Test
    void readsEveryLayerWithSpecificationDefaults() throws IOException {
        var ext = extensions("""
                "KHR_materials_clearcoat":{"clearcoatFactor":0.8,"clearcoatTexture":$T,"clearcoatRoughnessFactor":0.2,
                    "clearcoatRoughnessTexture":$T,"clearcoatNormalTexture":{"index":0,"scale":0.5,"texCoord":2}},
                "KHR_materials_transmission":{"transmissionFactor":0.9,"transmissionTexture":$T},
                "KHR_materials_volume":{"thicknessFactor":2,"thicknessTexture":$T,"attenuationDistance":4,"attenuationColor":[0.5,1,0]},
                "KHR_materials_ior":{"ior":1.8},
                "KHR_materials_sheen":{"sheenColorFactor":[0.1,0.2,0.3],"sheenColorTexture":$T,"sheenRoughnessFactor":0.4,"sheenRoughnessTexture":$T},
                "KHR_materials_specular":{"specularFactor":0.7,"specularTexture":$T,"specularColorFactor":[2,1,0.5],"specularColorTexture":$T},
                "KHR_materials_emissive_strength":{"emissiveStrength":12}""");
        assertEquals(0.8F, ext.clearcoat().factor());
        assertEquals(0.5F, ext.clearcoat().normalScale());
        assertEquals(2, ext.clearcoat().normalTexture().textureCoordinate());
        assertEquals(0.9F, ext.transmission().factor());
        assertEquals(4, ext.volume().attenuationDistance());
        assertEquals(1.8F, ext.ior());
        assertEquals(0.3F, ext.sheen().blue());
        assertEquals(2, ext.specular().red());
        assertEquals(12, ext.emissiveStrength());
        for (int slot = 0; slot < GltfMaterialExtensions.TEXTURES; slot++) assertNotNull(ext.texture(slot), "slot " + slot);

        var defaults = extensions("""
                "KHR_materials_clearcoat":{},"KHR_materials_transmission":{"transmissionFactor":1},"KHR_materials_volume":{"thicknessFactor":1},
                "KHR_materials_ior":{},"KHR_materials_sheen":{},"KHR_materials_specular":{},"KHR_materials_emissive_strength":{}""");
        assertEquals(GltfMaterialExtensions.NONE.withTransmission(new GltfMaterialExtensions.Transmission(1))
                .withVolume(new GltfMaterialExtensions.Volume(1, Float.POSITIVE_INFINITY, 1, 1, 1)), defaults);
        assertEquals(0.04F, defaults.dielectricReflectance(), 1e-6F);
        assertEquals(1, defaults.withIor(0).dielectricReflectance());
        assertEquals(0, GltfMaterialExtensions.Volume.absorption(0.1F, Float.POSITIVE_INFINITY));
        assertEquals(Math.log(2), GltfMaterialExtensions.Volume.absorption(0.25F, 2), 1e-6);
        assertTrue(Float.isFinite(GltfMaterialExtensions.Volume.absorption(0, 1)));
    }

    @Test
    void disabledLayersDoNotLoadTheirTextures() throws IOException {
        var fixture = new GltfFixture();
        fixture.texture(1, 1, -1);
        int material = fixture.material("""
                {"extensions":{"KHR_materials_clearcoat":{"clearcoatTexture":{"index":0}},"KHR_materials_sheen":{"sheenColorTexture":{"index":0}},
                 "KHR_materials_volume":{"thicknessFactor":1,"thicknessTexture":{"index":0}}}}""");
        try (var model = load(fixture.quad(material), "off.gltf")) {
            assertEquals(GltfMaterialExtensions.NONE, model.primitives().get(0).material().extensions());
            assertTrue(model.embeddedTextures().isEmpty());
            assertFalse(model.primitives().get(0).extended());
        }
    }

    @Test
    void malformedOptionalLayersFallBackAndRequiredLayersFail() throws IOException {
        for (String broken : List.of(
                "\"KHR_materials_ior\":{\"ior\":\"glass\"}",
                "\"KHR_materials_sheen\":{\"sheenColorFactor\":[1,0]}",
                "\"KHR_materials_clearcoat\":{\"clearcoatFactor\":1,\"clearcoatTexture\":{\"index\":9}}",
                "\"KHR_materials_clearcoat\":{\"clearcoatFactor\":1,\"clearcoatTexture\":{\"index\":0,\"texCoord\":7}}",
                "\"KHR_materials_specular\":[]",
                "\"KHR_materials_emissive_strength\":{\"emissiveStrength\":1e60}")) {
            assertEquals(GltfMaterialExtensions.NONE, extensions(broken), broken);
            String name = broken.substring(1, broken.indexOf('"', 1));
            var failure = assertThrows(GltfLoadException.class, () -> extensions(broken, name), broken);
            assertTrue(failure.getMessage().contains(name), failure.getMessage());
        }
        assertEquals(1, extensions("\"KHR_materials_clearcoat\":{\"clearcoatFactor\":3}").clearcoat().factor());
        assertEquals(1, extensions("\"KHR_materials_ior\":{\"ior\":0.4}").ior());
        assertEquals(0, extensions("\"KHR_materials_ior\":{\"ior\":0}").ior());
        assertThrows(GltfLoadException.class, () -> extensions("", "KHR_materials_iridescence"));
        assertEquals(GltfMaterialExtensions.NONE, extensions("\"KHR_materials_iridescence\":{\"iridescenceFactor\":1}"));
    }

    @Test
    void unlitIgnoresLayersAndFullMetalIgnoresTransmission() throws IOException {
        assertEquals(GltfMaterialExtensions.NONE, extensions("\"KHR_materials_unlit\":{},\"KHR_materials_clearcoat\":{\"clearcoatFactor\":1}"));
        var fixture = new GltfFixture();
        fixture.quad(fixture.material("{\"extensions\":{\"KHR_materials_transmission\":{\"transmissionFactor\":1}}}"));
        fixture.quad(fixture.material("{\"pbrMetallicRoughness\":{\"metallicFactor\":0},\"extensions\":{\"KHR_materials_transmission\":{\"transmissionFactor\":1}}}"));
        try (var model = load(fixture, "metal.gltf")) {
            assertFalse(model.primitives().get(0).material().transmissive());
            assertTrue(model.primitives().get(1).material().transmissive());
            assertTrue(model.hasTransmission(GltfRenderOptions.DEFAULT));
            assertFalse(model.supportsIconCache(GltfRenderOptions.DEFAULT));
            assertTrue(model.primitives().get(1).material().blends(false));
            assertFalse(model.primitives().get(1).material().blends(true));
        }
    }

    @Test
    void validatesPublicLayerValues() {
        assertThrows(IllegalArgumentException.class, () -> new GltfMaterialExtensions.Clearcoat(1.1F, 0));
        assertThrows(IllegalArgumentException.class, () -> new GltfMaterialExtensions.Transmission(Float.NaN));
        assertThrows(IllegalArgumentException.class, () -> new GltfMaterialExtensions.Volume(1, 0, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> GltfMaterialExtensions.NONE.withIor(0.5F));
        assertThrows(IllegalArgumentException.class, () -> GltfMaterialExtensions.NONE.withEmissiveStrength(-1));
        assertThrows(NullPointerException.class, () -> GltfMaterialExtensions.NONE.withSheen(null));
    }

    @Test
    void packsTransformsAndSharedTextures() throws IOException {
        var fixture = new GltfFixture();
        fixture.texture(1, 1, -1);
        int material = fixture.material("""
                {"extensions":{"KHR_materials_transmission":{"transmissionFactor":0.5,"transmissionTexture":{"index":0,"texCoord":3,
                 "extensions":{"KHR_texture_transform":{"offset":[0.1,0.2],"scale":[2,3],"rotation":1.5707964}}}}},
                 "pbrMetallicRoughness":{"metallicFactor":0}}""");
        try (var model = load(fixture.quad(material), "pack.gltf")) {
            float[] values = new float[23 * 4];
            GltfExtendedShader.pack(model.primitives().get(0).material(), values);
            int row = GltfMaterialExtensions.TRANSMISSION * 8;
            float u = 0.25F, v = 0.5F;
            var info = model.primitives().get(0).material().extensions().transmission().texture();
            float[] expected = info.transformedCoordinates(new float[]{u, v});
            assertEquals(expected[0], values[row] * u + values[row + 1] * v + values[row + 4], 1e-6F);
            assertEquals(expected[1], values[row + 2] * u + values[row + 3] * v + values[row + 5], 1e-6F);
            assertEquals(3, values[row + 6]);
            assertEquals(0.5F, values[18 * 4 + 3]);
            assertEquals(1, values[19 * 4 + 3]);
        }
    }

    @Test
    void loadsThirdUvSetAndRejectsTheFifth() throws IOException {
        for (int set : new int[]{2, 3, 4}) {
            var fixture = new GltfFixture();
            fixture.texture(1, 1, -1);
            int material = fixture.material("{\"pbrMetallicRoughness\":{\"baseColorTexture\":{\"index\":0,\"texCoord\":" + set + "}}}");
            int position = fixture.accessor(5126, "VEC3", 0, 0, 0, 1, 0, 0, 0, 1, 0);
            int first = fixture.accessor(5126, "VEC2", 0, 0, 0, 0, 0, 0);
            int extra = fixture.accessor(5126, "VEC2", 0.1F, 0.2F, 0.3F, 0.4F, 0.5F, 0.6F);
            fixture.primitive("\"POSITION\":" + position + ",\"TEXCOORD_0\":" + first + ",\"TEXCOORD_" + set + "\":" + extra,
                    fixture.accessor(5125, "SCALAR", 0, 1, 2), material);
            if (set == 4) {
                assertTrue(assertThrows(GltfLoadException.class, () -> load(fixture, "set.gltf")).getMessage().contains("TEXCOORD_4"));
                continue;
            }
            try (var model = load(fixture, "set.gltf")) {
                var primitive = model.primitives().get(0);
                assertTrue(primitive.extended());
                assertEquals(set - 1, primitive.additionalUvs().length);
                assertEquals(0.4F, primitive.compatibleUvs()[3]);
                if (set == 3) assertSame(primitive.textureCoordinates(), primitive.uvs(2));
                assertSame(primitive.textureCoordinates(), primitive.uvs(9));
            }
        }
    }

    private static GltfFixture tangentTriangle(boolean normals, float... tangent) {
        var fixture = new GltfFixture();
        fixture.texture(1, 1, -1);
        int material = fixture.material("{\"normalTexture\":{\"index\":0}}");
        String attributes = "\"POSITION\":" + fixture.accessor(5126, "VEC3", 0, 0, 0, 1, 0, 0, 0, 1, 0)
                + ",\"TEXCOORD_0\":" + fixture.accessor(5126, "VEC2", 0, 1, 1, 1, 0, 0)
                + ",\"TANGENT\":" + fixture.accessor(5126, "VEC4", tangent);
        if (normals) attributes += ",\"NORMAL\":" + fixture.accessor(5126, "VEC3", 0, 0, 1, 0, 0, 1, 0, 0, 1);
        return fixture.primitive(attributes, fixture.accessor(5125, "SCALAR", 0, 1, 2), material);
    }

    @Test
    void repairsDegenerateTangentsAndIgnoresTangentsWithoutNormals() throws IOException {
        try (var model = load(tangentTriangle(true, 2, 0, 0, -1, 0, 0, 0, 1, 0, 0, 1, 1), "tangent.gltf")) {
            var primitive = model.primitives().get(0);
            assertArrayEquals(new float[]{1, 0, 0, -1, 1, 0, 0, 1, 1, 0, 0, 1}, primitive.tangents(), 1e-5F);
            assertTrue(primitive.extended());
        }
        try (var model = load(tangentTriangle(false, 1, 0, 0, 1, 1, 0, 0, 1, 1, 0, 0, 1), "flat.gltf")) {
            assertNull(model.primitives().get(0).tangents());
            assertFalse(model.primitives().get(0).extended());
        }
    }

    @Test
    void derivedTangentsFollowMirroredUvsAndSurviveMissingUvs() {
        float[] positions = {0, 0, 0, 1, 0, 0, 0, 1, 0}, normals = {0, 0, 1, 0, 0, 1, 0, 0, 1};
        int[] indices = {0, 1, 2};
        assertArrayEquals(new float[]{1, 0, 0, 1}, java.util.Arrays.copyOf(
                GltfTangents.derive(positions, normals, new float[]{0, 1, 1, 1, 0, 0}, indices), 4), 1e-6F);
        assertArrayEquals(new float[]{-1, 0, 0, -1}, java.util.Arrays.copyOf(
                GltfTangents.derive(positions, normals, new float[]{1, 1, 0, 1, 1, 0}, indices), 4), 1e-6F);
        float[] fallback = GltfTangents.derive(positions, normals, new float[6], indices);
        assertEquals(1, new Vector3f(fallback[0], fallback[1], fallback[2]).length(), 1e-6F);
        assertEquals(0, fallback[2], 1e-6F);
    }

    @Test
    void tangentsFollowMorphsMirroredSkinsAndStreamedTransforms() {
        float[] tangents = {1, 0, 0, 1};
        var material = new GltfMaterial(null, null, new GltfTextureInfo(ResourceLocation.fromNamespaceAndPath("test", "n"),
                0, 0, 0, 1, 1, 0, GltfSampler.DEFAULT), null, null, 1, 1, 1, 1, 0, 1, 1, 1, 0, 0, 0,
                GltfMaterial.AlphaMode.OPAQUE, 0.5F, false, false);
        var primitive = new GltfPrimitive(new float[]{0, 0, 0}, new float[]{0, 0, 1}, new float[2], new float[2],
                new float[][]{{0.3F, 0.4F}}, tangents, new float[]{1, 1, 1, 1}, new float[4], new float[]{1, 0, 0, 0},
                new float[][]{new float[3]}, new float[][]{new float[3]}, new float[][]{{-1, 1, 0}}, new int[]{0, 0, 0}, material,
                new Matrix4f(), 0, 0, List.of(new Matrix4f()));
        float[] mirror = new Matrix4f().scale(1, -1, 1).get(new float[16]);
        var deformed = GltfRenderer.deformGeometry(primitive, mirror, new float[]{1});
        assertArrayEquals(new float[]{0, -1, 0, -1}, deformed.tangents(), 1e-6F);
        assertArrayEquals(new float[]{1, 0, 0, 1}, tangents);

        Matrix4f pose = new Matrix4f().translate(5, 0, 0).scale(-2, 2, 2);
        ByteBuffer bytes = GltfStreamWriter.indexed(primitive, primitive.baseGeometry(), pose,
                new Matrix3f(pose).invert().transpose(), 0, 0, true);
        try {
            assertEquals(72, bytes.remaining());
            assertEquals(-32767, bytes.getShort(44));
            assertEquals(-32767, bytes.getShort(50));
            assertEquals(0.3F, bytes.getFloat(52));
            assertEquals(2, bytes.getFloat(68), 1e-5F);
        } finally {
            GltfStreamWriter.clear();
        }
    }

    @Test
    void windingFollowsNodesInstancesAndSkinRoots() throws IOException {
        var fixture = new GltfFixture();
        fixture.quad(fixture.material("{}")).node("{\"mesh\":0,\"scale\":[-1,1,1],\"children\":[1]}")
                .node("{\"mesh\":0,\"scale\":[1,-1,1]}").extra("\"scenes\":[{\"nodes\":[0]}]");
        try (var model = load(fixture, "mirror.gltf")) {
            var state = model.renderState(GltfRenderOptions.DEFAULT);
            var first = model.primitives().get(0);
            assertTrue(model.mirrored(first, state, state.transforms()[0]));
            assertFalse(model.mirrored(model.primitives().get(1), state, state.transforms()[1]));
            assertArrayEquals(new int[]{0, 2, 1, 0, 3, 2}, first.windingIndices(first.indices(), true));
            assertSame(first.indices(), first.windingIndices(first.indices(), false));
            assertTrue(GltfNativeBatch.flips(first, new Matrix4f().scale(-1, 1, 1)));
            assertFalse(GltfNativeBatch.flips(first, new Matrix4f()));
        }
        var nodes = List.of(node(-1, 1, 2), node(0), node(0, 3), node(2));
        assertEquals(0, GltfNode.commonAncestor(nodes, new int[]{1, 3}));
        assertEquals(2, GltfNode.commonAncestor(nodes, new int[]{2, 3}));
        assertEquals(-1, GltfNode.commonAncestor(List.of(node(-1), node(-1)), new int[]{0, 1}));
    }

    private static GltfNode node(int parent, int... children) {
        return new GltfNode("n", parent, children, -1, -1, null, new Vector3f(), new org.joml.Quaternionf(), new Vector3f(1), new float[0]);
    }

    @Test
    void overridesKeepAndReplaceLayers() throws IOException {
        var glass = GltfMaterialExtensions.NONE.withTransmission(new GltfMaterialExtensions.Transmission(1));
        var fixture = new GltfFixture();
        fixture.quad(fixture.material("""
                {"name":"Body","pbrMetallicRoughness":{"metallicFactor":0},"extensions":{"KHR_materials_clearcoat":{"clearcoatFactor":1}}}"""));
        try (var model = load(fixture, "override.gltf")) {
            var tint = GltfAppearance.DEFAULT.all(GltfMaterialOverride.NONE.tint(0.5F, 1, 1, 1));
            var tinted = model.primitives(GltfRenderOptions.DEFAULT.withAppearance(tint)).get(0);
            assertEquals(1, tinted.material().extensions().clearcoat().factor());
            var swapped = model.primitives(GltfRenderOptions.DEFAULT.withAppearance(
                    GltfAppearance.DEFAULT.material("Body", GltfMaterialOverride.NONE.extensions(glass)))).get(0);
            assertEquals(glass, swapped.material().extensions());
            assertTrue(swapped.material().transmissive());
            assertFalse(model.primitives().get(0).material().transmissive());
            assertSame(model.primitives().get(0), swapped.geometryOwner());
            var texture = ResourceLocation.fromNamespaceAndPath("example", "textures/coat.png");
            var textured = GltfMaterialOverride.NONE.texture(GltfMaterialOverride.Slot.CLEARCOAT, texture)
                    .apply(model.primitives().get(0).material());
            assertEquals(texture, textured.extensions().clearcoat().texture().texture());
            assertEquals(new GltfMaterialOverride(null, java.util.Map.of(), null, null), GltfMaterialOverride.NONE);
        }
    }

    @Test
    void shaderPackMapsEncodeLayers() {
        var base = new GltfMaterial(null, null, null, null, null, 1, 1, 1, 1, 0, 1, 1, 1, 0, 0, 0,
                GltfMaterial.AlphaMode.OPAQUE, 0.5F, false, false);
        var format = GltfClientConfig.ShaderMaterialFormat.LAB_PBR;
        var dense = base.withExtensions(GltfMaterialExtensions.NONE.withIor(2));
        assertNotEquals(new GltfShaderMaterialTextures.Key(base, format), new GltfShaderMaterialTextures.Key(dense, format));
        assertEquals(1 / 9F, GltfMaterialReference.reflectance(dense.extensions(), 1, -1), 1e-5F);
        assertEquals(28, GltfMaterialReference.encodeSpecular(1, 0, 1 / 9F, 0, true) >>> 8 & 255);
        assertEquals(229, GltfMaterialReference.encodeSpecular(1, 0, 1, 0, true) >>> 8 & 255);
        var glass = base.withExtensions(GltfMaterialExtensions.NONE.withTransmission(new GltfMaterialExtensions.Transmission(1)));
        assertEquals(0.15F, glass.compatibleAlpha(), 1e-6F);
        assertEquals(1, base.compatibleAlpha());
        var bottle = glass.withExtensions(glass.extensions().withVolume(new GltfMaterialExtensions.Volume(2, 1, 0.5F, 1, 0.25F)));
        assertEquals(0.25F, bottle.compatibleRed(), 1e-5F);
        assertEquals(124 / 255f, GltfMaterial.srgb(0.8f * bottle.compatibleRed()));
        assertEquals(0, GltfMaterial.srgb(0));
        assertEquals(1, GltfMaterial.srgb(1));
        assertEquals(1, bottle.compatibleGreen());
        assertEquals(1 - 0.85F * (0.25F + 1 + 0.0625F) / 3, bottle.compatibleAlpha(), 1e-5F);
        assertEquals(1, base.compatibleRed());
    }

    @Test
    void loadsLayersFromBinaryContainers() throws IOException {
        var fixture = new GltfFixture().require("KHR_materials_clearcoat");
        fixture.quad(fixture.material("{\"extensions\":{\"KHR_materials_clearcoat\":{\"clearcoatFactor\":0.5}}}"));
        try (var model = load(fixture, "binary.glb")) {
            assertEquals(0.5F, model.primitives().get(0).material().extensions().clearcoat().factor());
        }
    }
}
