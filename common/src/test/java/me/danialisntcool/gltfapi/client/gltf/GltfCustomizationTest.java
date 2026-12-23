package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.vertex.PoseStack;
import me.danialisntcool.gltfapi.api.client.*;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import net.minecraft.client.renderer.culling.Frustum;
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
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class GltfCustomizationTest {
    @TempDir Path pack;
    private static final GltfRenderOptions BASE = GltfRenderOptions.DEFAULT;
    private static final ResourceLocation MODEL = ResourceLocation.fromNamespaceAndPath("test", "models/gltf/body.gltf");
    private static final String MAPPING = """
            {"material":1,"variants":[0,1]}
            """;

    private GltfModel load(String mapping) throws IOException {
        var data = ByteBuffer.allocate(68).order(ByteOrder.LITTLE_ENDIAN);
        for (float value : new float[]{0,0,0, 1,0,0, 0,1,0, 0,1, 0,0,0, 4,0,0}) data.putFloat(value);
        var file = Files.createDirectories(pack.resolve("assets/test/models/gltf")).resolve("body.gltf");
        Files.writeString(file, """
                {"asset":{"version":"2.0"},
                 "extensionsUsed":["KHR_materials_variants","KHR_texture_transform"],
                 "extensionsRequired":["KHR_materials_variants"],
                 "extensions":{"KHR_materials_variants":{"variants":[{"name":"Glass"},{"name":"Clear"},{"name":"Plain"}]}},
                 "buffers":[{"byteLength":68,"uri":"data:application/octet-stream;base64,%s"}],
                 "bufferViews":[{"buffer":0,"byteLength":36},{"buffer":0,"byteOffset":36,"byteLength":8},
                     {"buffer":0,"byteOffset":44,"byteLength":24}],
                 "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},
                     {"bufferView":1,"componentType":5126,"count":2,"type":"SCALAR"},
                     {"bufferView":2,"componentType":5126,"count":2,"type":"VEC3"}],
                 "images":[{"uri":"data:image/png;base64,AA=="},{"uri":"missing.png"}],
                 "textures":[{"source":0},{"source":1}],
                 "materials":[{"name":"Paint"},{"name":"Window","alphaMode":"BLEND","doubleSided":true,
                     "pbrMetallicRoughness":{"baseColorTexture":{"index":0,"texCoord":1,
                     "extensions":{"KHR_texture_transform":{"offset":[0.25,0.5]}}}}},
                     {"name":"Unused","normalTexture":{"index":1}}],
                 "meshes":[{"primitives":[{"attributes":{"POSITION":0},"material":0,
                     "extensions":{"KHR_materials_variants":{"mappings":[%s]}}},
                     {"attributes":{"POSITION":0},"material":0}]}],
                 "nodes":[{"mesh":0,"name":"body","children":[1]},
                     {"mesh":0,"name":"arm","translation":[3,0,0],"children":[2]},
                     {"name":"socket","translation":[1,0,0]},{"name":"outside"}],
                 "scenes":[{"name":"main","nodes":[0]},{"name":"other","nodes":[3]}],
                 "animations":[{"name":"Move","samplers":[{"input":1,"output":2}],
                     "channels":[{"sampler":0,"target":{"node":0,"path":"translation"}}]}]}
                """.formatted(Base64.getEncoder().encodeToString(data.array()), mapping));
        try (var resources = new MultiPackResourceManager(PackType.CLIENT_RESOURCES,
                List.of(TestPlatform.pack("test", pack)))) {
            return GltfLoader.load(resources, MODEL);
        }
    }

    @Test
    void variantsSelectMappedMaterialsAndShareUnderlyingGeometry() throws IOException {
        try (var model = load(MAPPING)) {
            assertEquals(List.of("Paint", "Window", "Unused"), model.materialNames());
            assertEquals(List.of("Glass", "Clear", "Plain"), model.variantNames());
            assertEquals(1, model.embeddedTextures().size());
            assertTrue(model.material(2).isEmpty());
            var glass = BASE.withAppearance(GltfAppearance.DEFAULT.variant("Glass"));
            var selected = model.primitives(glass);
            var original = model.primitives(BASE);
            assertSame(selected, model.primitives(glass));
            assertSame(original.get(0), selected.get(0).geometryOwner());
            assertSame(selected.get(0), selected.get(2).materialOwner());
            assertSame(original.get(2), selected.get(2).poseSource());
            assertSame(original.get(1), selected.get(1));
            assertSame(original.get(0), model.primitives(BASE.withAppearance(GltfAppearance.DEFAULT.variant("Plain"))).get(0));
            assertSame(model.material(1).orElseThrow(), selected.get(0).material());
            assertSame(selected.get(0).material(), model.primitives(BASE.withAppearance(
                    GltfAppearance.DEFAULT.variant(1))).get(0).material());
            assertEquals(0.25f, selected.get(0).compatibleUvs()[0]);
            assertEquals(0, original.get(0).compatibleUvs()[0]);
            assertTrue(GltfRenderer.canInstance(model, BASE));
            assertFalse(GltfRenderer.canInstance(model, glass));
            assertSame(model.renderState(BASE), model.renderState(glass));
            assertFalse(model.supportsIconCache(glass));
            assertEquals(model.primitives(BASE),
                    model.primitives(BASE.withAppearance(GltfAppearance.DEFAULT.variant("Missing"))));
        }
    }

    @Test
    void namedTextureAndEmissionEditsFollowTheSelectedSlot() throws IOException {
        try (var model = load(MAPPING)) {
            var path = ResourceLocation.fromNamespaceAndPath("example", "textures/red.png");
            var material = GltfMaterialOverride.NONE.texture(GltfMaterialOverride.Slot.BASE_COLOR, path)
                    .emissive(1, 0.5f, 0).tint(0.5f, 1, 0, 1);
            var appearance = GltfAppearance.DEFAULT.variant("Glass").material("Window", material);
            var selected = model.primitives(BASE.withAppearance(appearance));
            GltfMaterial m = selected.get(0).material();
            assertEquals(path, m.baseColorTexture().texture());
            assertEquals(1, m.baseColorTexture().textureCoordinate());
            assertEquals(0.25f, selected.get(0).compatibleUvs()[0]);
            assertEquals(0.5f, m.emissiveGreen());
            assertEquals(0.5f, m.red());
            assertEquals(1, selected.get(1).material().red());
            assertEquals(0, model.material(1).orElseThrow().emissiveGreen());
            assertTrue(m.doubleSided());
            var replacement = GltfMaterialOverride.NONE.replaceWith(model.material(0).orElseThrow());
            var opaque = BASE.withAppearance(appearance.material(1, replacement));
            assertTrue(GltfRenderer.canInstance(model, opaque));
            assertSame(model.primitives().get(0), model.primitives(opaque).get(0));
            assertFalse(GltfRenderer.canInstance(model, BASE.withAppearance(
                    GltfAppearance.DEFAULT.all(GltfMaterialOverride.NONE.tint(1, 1, 1, 0.5f)))));
        }
    }

    @Test
    void theMaterialBuilderKeepsEveryProperty() {
        var info = new GltfTextureInfo(ResourceLocation.fromNamespaceAndPath("test", "map"), 1, 0.1f, 0.2f, 3, 4, 0.5f, GltfSampler.DEFAULT);
        var full = new GltfMaterial(info, info, info, info, info, 0.1f, 0.2f, 0.3f, 0.4f, 0.5f, 0.6f, 0.7f, 0.8f, 0.9f, 0.11f, 0.12f,
                GltfMaterial.AlphaMode.MASK, 0.13f, true, true, GltfMaterialExtensions.NONE.withIor(1.3f));
        assertEquals(full, me.danialisntcool.gltfapi.api.client.GltfMaterialBuilder.from(full).build());
        var plain = me.danialisntcool.gltfapi.api.client.GltfMaterialBuilder.create().baseColorTexture(info.texture()).cutout(0.3f).build();
        assertEquals(info.texture(), plain.baseColorTexture().texture());
        assertEquals(GltfMaterial.AlphaMode.MASK, plain.alphaMode());
        assertEquals(0, plain.metallicFactor());
        assertEquals(1, plain.red());
    }

    @Test
    void streamedVertexTemplatesDoNotLeakBetweenInstances() throws IOException {
        try (var model = load(MAPPING)) {
            var tinted = GltfAppearance.DEFAULT.all(GltfMaterialOverride.NONE.tint(0.5f, 1, 1, 1));
            var format = GltfClientConfig.ShaderMaterialFormat.LAB_PBR;
            var base = model.primitives().get(0).material();
            var red = model.primitives(BASE.withAppearance(tinted)).get(0).material();
            assertEquals(new GltfShaderMaterialTextures.Key(base, format), new GltfShaderMaterialTextures.Key(red, format));
            var glow = GltfMaterialOverride.NONE.emissive(1, 0, 0).apply(red);
            var original = model.primitives().get(0);
            var pulse = original.withMaterial(GltfMaterialOverride.NONE.emissive(1, 0, 0).apply(base), null);
            assertSame(original.shaderVertexOwner(), pulse.shaderVertexOwner());
            assertNotSame(original.shaderVertexOwner(), original.withMaterial(red, null).shaderVertexOwner());
            assertNotEquals(new GltfShaderMaterialTextures.Key(base, format), new GltfShaderMaterialTextures.Key(glow, format));
            for (int i = 0; i < 4; i++) {
                var p = model.primitives(i % 2 == 0 ? BASE : BASE.withAppearance(tinted)).get(0);
                ByteBuffer data = GltfStreamWriter.indexed(p, p.baseGeometry(), new Matrix4f(), new Matrix3f(), 240, 0, false);
                assertEquals(i % 2 == 0 ? 255 : 188, data.get(12) & 255);
            }
        } finally {
            GltfStreamWriter.clear();
        }
    }

    @Test
    void hidesJustAMeshOrTheWholeSubtreeWithoutChangingCachedScenes() throws IOException {
        try (var model = load(MAPPING)) {
            var builder = GltfNodeOverrides.builder().hide("arm");
            var hidden = BASE.withNodes(builder.build());
            var tree = BASE.withNodes(builder.hideTree("arm").build());
            var shown = BASE.withNodes(builder.show("arm").build());
            assertTrue(model.nodeTransform("arm", hidden).isEmpty());
            assertTrue(model.nodeTransform("socket", hidden).isPresent());
            assertTrue(model.nodeTransform("socket", tree).isEmpty());
            assertTrue(model.nodeTransform("arm", shown).isPresent());
            assertTrue(model.nodeTransform(1, BASE).isPresent());
            assertTrue(model.nodeTransform(3, BASE).isEmpty());
            assertTrue(model.nodeTransform("outside", tree.withScene("other")).isPresent());
            assertTrue(model.nodeTransform("missing", BASE).isEmpty());
            assertTrue(model.renderBounds(tree).maximum().x < 1.01f);
            assertTrue(model.renderBounds(BASE).maximum().x > 3.99f);
            assertNotSame(model.renderState(hidden), model.renderState(tree));
            assertTrue(model.supportsIconCache(hidden));
            assertTrue(model.supportsIconCache(tree));
        }
    }

    @Test
    void animatedSocketComposesOffsetsScaleRotationsAndSceneMembership() throws IOException {
        try (var model = load(MAPPING)) {
            var controller = new GltfAnimationController(model.animationClips());
            controller.layer("body").state("move", "Move", GltfAnimationController.Playback.LOOP).play("move");
            controller.advance(0.5);
            var nodes = GltfNodeOverrides.builder().translate("body", 1, 0, 0).scale("body", 2, 1, 1)
                    .translate("arm", 2, 0, 0).build();
            var edited = BASE.withNodes(nodes).withPose(controller.pose()).withScene("main");
            var socket = model.nodeTransform(2, edited).orElseThrow();
            assertEquals(15, socket.m30());
            socket.m30(-1);
            assertEquals(15, model.nodeTransform("socket", edited).orElseThrow().m30());
            assertEquals(4, model.nodeTransform("socket", BASE).orElseThrow().m30());
            var rotated = edited.withNodeRotationOffsets(new GltfNodeRotationOffsets()
                    .set("arm", new Quaternionf().rotateZ((float) Math.PI)));
            assertEquals(11, model.nodeTransform(2, rotated).orElseThrow().m30(), 1e-5);
            var indexed = GltfNodeOverrides.builder().hide("arm")
                    .node(1, GltfNodeOverrides.Edit.DEFAULT.translate(-1, 0, 0)).build();
            assertEquals(2, model.nodeTransform("arm", BASE.withNodes(indexed)).orElseThrow().m30());
        }
    }

    @Test
    void attachmentKeepsParentStackAndWorldCullingIndependent() throws IOException {
        try (var model = load(MAPPING)) {
            var stack = new PoseStack();
            stack.translate(10, 0, 0);
            var options = BASE.withTransform(new Vector3f(2, 0, 0), new Quaternionf(), new Vector3f(2, 1, 1));
            var context = new GltfRenderContext(stack, type -> null, 15, 42, options)
                    .withCulling(new Frustum(new Matrix4f(), new Matrix4f()), new Matrix4f().translation(100, 0, 0))
                    .withRenderMode(GltfRenderMode.BUFFERED);
            var child = BASE.withTransform(new Vector3f(1, 0, 0), new Quaternionf(), new Vector3f(1));
            var attached = context.atNode(model.nodeTransform("socket", options).orElseThrow(), child);
            assertEquals(20, attached.poseStack().last().pose().m30());
            assertEquals(0.5, attached.poseStack().last().normal().m00(), 1e-5);
            assertEquals(112, attached.modelToWorld().mul(child.transformationMatrix()).m30());
            assertEquals(10, stack.last().pose().m30());
            assertEquals(100, context.modelToWorld().m30());
            assertSame(context.frustum(), attached.frustum());
            assertSame(child, attached.options());
            assertEquals(15, attached.packedLight());
            assertEquals(42, attached.packedOverlay());
            assertEquals(GltfRenderMode.BUFFERED, attached.renderMode());
        }
    }

    @Test
    void staticLooksRemainCacheableButExternalTextureChangesStayLive() throws IOException {
        try (var model = load(MAPPING)) {
            var edits = GltfNodeOverrides.builder().hide("arm").build();
            var tint = GltfMaterialOverride.NONE.tint(1, 0.3f, 0.5f, 1);
            var appearance = GltfAppearance.DEFAULT.variant("Plain").all(tint);
            var staticLook = BASE.withNodes(edits).withAppearance(appearance);
            assertTrue(model.supportsIconCache(staticLook));
            var texture = ResourceLocation.fromNamespaceAndPath("example", "textures/animated.png");
            var dynamic = staticLook.withAppearance(appearance.material("Paint",
                    GltfMaterialOverride.NONE.texture(GltfMaterialOverride.Slot.BASE_COLOR, texture)));
            assertFalse(model.supportsIconCache(dynamic));
            assertFalse(model.supportsIconCache(staticLook.withAnimation("Move", 0)));
            assertFalse(model.supportsIconCache(staticLook.withAppearance(appearance.variant("Glass"))));
        }
    }

    @Test
    void optionsSurviveLodAndQueuedRequests() {
        var appearance = GltfAppearance.DEFAULT.variant(0);
        var edits = GltfNodeOverrides.builder().hide("arm").build();
        var rotations = new GltfNodeRotationOffsets().set(0, new Quaternionf());
        var options = BASE.withNodes(edits).withAppearance(appearance)
                .withAnimation("Move", 0.37f).withNodeRotationOffsets(rotations);
        var sampled = new GltfAnimationLod(1, 10).sample(options, 4);
        var context = new GltfRenderContext(new PoseStack(), type -> null, 15, 42, sampled);
        var request = new GltfRenderRequest(GltfApi.model(MODEL), context);
        rotations.clear();
        assertSame(edits, request.context().options().nodes());
        assertSame(appearance, request.context().options().appearance());
        assertFalse(request.context().options().nodeRotationOffsets().isEmpty());
        assertEquals(0.3f, request.context().options().animationTimeSeconds());
    }

    @Test
    void rejectsMalformedMappingsAndInvalidEdits() {
        for (String entries : List.of("0,0", "-1", "0.5", "3", "")) {
            assertThrows(GltfLoadException.class, () -> load(MAPPING.replace("0,1", entries)));
        }
        assertThrows(GltfLoadException.class, () -> load(MAPPING + "," + MAPPING));
        assertThrows(GltfLoadException.class, () -> load(MAPPING.replace(":1,", ":9,")));
        assertThrows(IllegalArgumentException.class, () -> GltfNodeOverrides.builder().scale("body", 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> GltfNodeOverrides.builder().translate("body", 0, Float.NaN, 0));
        assertThrows(IllegalArgumentException.class, () -> GltfMaterialOverride.NONE.tint(1.1f, 0, 0, 0));
    }
}
