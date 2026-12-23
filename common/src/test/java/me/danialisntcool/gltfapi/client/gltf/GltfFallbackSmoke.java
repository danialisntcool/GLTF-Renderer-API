package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.platform.Platform;
import me.danialisntcool.gltfapi.api.client.GltfRenderContext;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexSorting;
import me.danialisntcool.gltfapi.api.client.GltfApi;
import me.danialisntcool.gltfapi.api.client.GltfDrawResult;
import me.danialisntcool.gltfapi.api.client.GltfModelHandle;
import me.danialisntcool.gltfapi.api.client.GltfRenderMode;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import me.danialisntcool.gltfapi.api.client.GltfRenderRequest;
import me.danialisntcool.gltfapi.api.client.GltfScreenLod;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

import static me.danialisntcool.gltfapi.client.gltf.GltfRenderHarness.check;
import static me.danialisntcool.gltfapi.client.gltf.GltfRenderHarness.model;
import static me.danialisntcool.gltfapi.client.gltf.GltfRenderHarness.unsafe;

public final class GltfFallbackSmoke {
    private static final GltfRenderOptions DEFAULT = GltfRenderOptions.DEFAULT;

    public static void verify() throws Exception {
        try (var h = new GltfRenderHarness(64)) {
            color(h, "red", "1,0,0", false, 0, 1);
            color(h, "blue", "0,0,1", false, 0, 1);
            color(h, "both", "1,1,1", true, 2.25F, 2.75F);
            color(h, "tiled", "1,1,1", false, 0, 3);
            var cube = new GltfFixture();
            cube.box(cube.material("{}")).write(h.pack, "cube.gltf");
            h.reload();
            drawResults(h);
            glowingEntities(h);
            missingLevels(h);
            callerDissolveWins(h);
            orthographicWorld(h);
            viewportPerView(h);
            bakedSidesAndUvs(h);
            blockStatesTurnModelsInPlace();
            facesOnTheEdgeHideBehindNeighbours();
            mistypedReload(h);
            h.checkErrors("fallbacks");
        }
        System.out.println("Missing LOD levels, isometric views, baked sides, baked UVs and mistyped reloads passed");
    }

    private static void color(GltfRenderHarness h, String name, String rgb, boolean sides, float low, float high) throws Exception {
        var fixture = new GltfFixture();
        int position = fixture.accessor(5126, "VEC3", -1, -1, 0, 1, -1, 0, 1, 1, 0, -1, 1, 0);
        int normal = fixture.accessor(5126, "VEC3", 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1);
        int uv = fixture.accessor(5126, "VEC2", low, high, high, high, high, low, low, low);
        int indices = fixture.accessor(5125, "SCALAR", 0, 1, 2, 0, 2, 3);
        int material = fixture.material("{\"doubleSided\":" + sides + ",\"pbrMetallicRoughness\":{\"baseColorFactor\":[" + rgb
                + ",1]},\"extensions\":{\"KHR_materials_unlit\":{}}}");
        fixture.primitive("\"POSITION\":%d,\"NORMAL\":%d,\"TEXCOORD_0\":%d".formatted(position, normal, uv), indices, material)
                .write(h.pack, name + ".gltf");
    }

    private static float[] lod(GltfRenderHarness h, GltfScreenLod.Selector selector, float distance, GltfRenderOptions options) {
        h.begin(0, 0, 0);
        check(GltfApi.renderLod(selector, h.context(new Matrix4f().translation(0, 0, -distance), options, GltfRenderMode.NATIVE)), "No level was drawn");
        h.buffers.endBatch();
        return h.pixel(0.5F, 0.5F);
    }

    private static void glowingEntities(GltfRenderHarness h) {
        var requested = new java.util.ArrayList<net.minecraft.client.renderer.RenderType>();
        var outlines = new net.minecraft.client.renderer.OutlineBufferSource(h.buffers) {
            private final com.mojang.blaze3d.vertex.BufferBuilder ignored = new me.danialisntcool.gltfapi.client.platform.MeshWriter(4096)
                    .begin(com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS, com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_TEX);

            @Override
            public com.mojang.blaze3d.vertex.VertexConsumer getBuffer(net.minecraft.client.renderer.RenderType type) {
                requested.add(type);
                return ignored;
            }
        };
        var pose = new Matrix4f().translation(0, 0, -4);
        for (int call = 0; call < 4; call++) {
            h.begin(0, 0, 0);
            if (call == 3) h.drawBuffered("red.gltf", pose, DEFAULT);
            else h.draw("red.gltf", pose);
            try (var expected = h.image()) {
                h.begin(0, 0, 0);
                requested.clear();
                var stack = new com.mojang.blaze3d.vertex.PoseStack();
                Platform.multiply(stack, pose);
                var context = new GltfRenderContext(stack, outlines, 0x00f000f0, net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY, DEFAULT).withRenderMode(GltfRenderMode.NATIVE);
                if (call == 0) GltfApi.draw(model("red.gltf"), context);
                else if (call == 1) GltfApi.submit(model("red.gltf"), context);
                else if (call == 2) GltfApi.renderBatch(List.of(new GltfRenderRequest(model("red.gltf"), context)));
                else GltfApi.renderBuffered(model("red.gltf"), context);
                h.buffers.endBatch();
                try (var glowing = h.image()) {
                    check(GltfRenderHarness.difference(expected, glowing) < 0.01, "A glowing entity changed its model: " + call);
                }
                check(requested.size() == 1 && requested.get(0).isOutline(), "Expected one outline and no body in the outline buffers: " + requested);
            }
        }
    }

    private static void drawResults(GltfRenderHarness h) {
        var shown = new Matrix4f().translation(0, 0, -4);
        var behind = new Matrix4f().translation(0, 0, 40);
        for (boolean queued : new boolean[]{false, true}) {
            h.begin(0, 0, 0);
            if (queued) GltfWorldQueue.begin(new Matrix4f(), Vec3.ZERO);
            for (Matrix4f pose : List.of(shown, behind)) {
                var context = h.context(pose, DEFAULT, GltfRenderMode.NATIVE);
                var expected = pose == behind ? GltfDrawResult.CULLED : GltfDrawResult.DRAWN;
                check(GltfApi.draw(model("red.gltf"), context) == expected, "draw reported something else than " + expected);
                check(GltfApi.render(model("red.gltf"), context) == expected.visible(), "render disagrees with draw");
                var submitted = GltfApi.submit(model("red.gltf"), context);
                check(submitted == (pose == behind ? GltfDrawResult.CULLED : queued ? GltfDrawResult.QUEUED : GltfDrawResult.DRAWN), "submit reported " + submitted);
                check(GltfApi.renderWorld(model("red.gltf"), context) == submitted.visible(), "renderWorld disagrees with submit");
            }
            GltfWorldQueue.reset();
        }
        var gone = h.context(shown, DEFAULT, GltfRenderMode.NATIVE);
        check(GltfApi.draw(model("gone.gltf"), gone) == GltfDrawResult.NOT_LOADED && GltfApi.submit(model("gone.gltf"), gone) == GltfDrawResult.NOT_LOADED,
                "A missing model is not reported");
        h.begin(0, 0, 0);
        check(GltfApi.renderBatch(List.of(new GltfRenderRequest(model("red.gltf"), gone), new GltfRenderRequest(model("gone.gltf"), gone),
                new GltfRenderRequest(model("blue.gltf"), h.context(behind, DEFAULT, GltfRenderMode.NATIVE)))) == 1, "renderBatch counted a hidden or missing model");
    }

    private static void missingLevels(GltfRenderHarness h) {
        GltfModelHandle gone = model("gone.gltf"), red = model("red.gltf"), blue = model("blue.gltf");
        var first = new GltfScreenLod(List.of(new GltfScreenLod.Level(gone, 60), new GltfScreenLod.Level(red, 20), new GltfScreenLod.Level(blue, 0)), 0, 0);
        check(lod(h, first.selector(), 2, DEFAULT)[0] > 0.9F, "A missing best level did not fall back to the next one");
        check(lod(h, first.selector(), 40, DEFAULT)[2] > 0.9F, "Distance no longer selects the coarse level");
        var last = new GltfScreenLod(List.of(new GltfScreenLod.Level(red, 60), new GltfScreenLod.Level(gone, 0)), 0, 0);
        check(lod(h, last.selector(), 40, DEFAULT)[0] > 0.9F, "A missing coarse level left a hole");
    }

    private static void callerDissolveWins(GltfRenderHarness h) {
        var selector = new GltfScreenLod(List.of(new GltfScreenLod.Level(model("red.gltf"), 30), new GltfScreenLod.Level(model("blue.gltf"), 0)), 0, 2).selector();
        lod(h, selector, 2, DEFAULT);
        lod(h, selector, 12, DEFAULT);
        check(selector.transition() > 0, "No transition to test");
        h.begin(0, 0, 0);
        GltfApi.renderLod(selector, h.context(new Matrix4f().translation(0, 0, -2), DEFAULT.withDissolve(0.3F), GltfRenderMode.NATIVE));
        int filled = 0;
        for (int y = 24; y < 40; y++) for (int x = 24; x < 40; x++) {
            float[] pixel = h.pixel((x + 0.5F) / 64, (y + 0.5F) / 64);
            if (pixel[0] + pixel[2] > 0.5F) filled++;
        }
        check(filled > 50 && filled < 110, "A level change replaced the caller's fade: " + filled + " of 256");
    }

    private static void viewportPerView(GltfRenderHarness h) {
        h.begin(0, 0, 0);
        check(GltfFrame.viewportHeight() == 64, "Unexpected viewport");
        org.lwjgl.opengl.GL11.glViewport(0, 0, 16, 16);
        try {
            GltfWorldQueue.begin(new Matrix4f(), Vec3.ZERO);
            check(GltfFrame.viewportHeight() == 16, "A mirror kept the viewport of an earlier view");
        } finally {
            GltfWorldQueue.reset();
            org.lwjgl.opengl.GL11.glViewport(0, 0, 64, 64);
        }
    }

    private static void orthographicWorld(GltfRenderHarness h) {
        h.begin(0, 0, 0);
        RenderSystem.setProjectionMatrix(new Matrix4f().ortho(-2, 2, -2, 2, 0.05F, 50), VertexSorting.ORTHOGRAPHIC_Z);
        check(GltfRenderer.drawsGui(), "A GUI projection was not recognised");
        GltfWorldQueue.begin(new Matrix4f(), Vec3.ZERO);
        try {
            check(!GltfRenderer.drawsGui(), "An isometric level view counts as a GUI");
            var before = GltfRenderMetrics.snapshot();
            for (int index = 0; index < 4; index++) {
                GltfApi.renderWorld(model("red.gltf"), h.context(new Matrix4f().translation(index - 1.5F, 0, -5).scale(0.4F), DEFAULT, GltfRenderMode.NATIVE));
            }
            GltfWorldQueue.finish();
            check(GltfRenderMetrics.snapshot().minus(before).draws() == 1, "Isometric views lost batching");
            check(h.pixel(0.625F, 0.5F)[0] > 0.9F, "An isometric view drew nothing");
        } finally {
            GltfWorldQueue.reset();
        }
        check(GltfRenderer.drawsGui(), "The level flag stayed set");
    }

    private static void bakedSidesAndUvs(GltfRenderHarness h) throws Exception {
        TextureAtlasSprite sprite = (TextureAtlasSprite) unsafe().allocateInstance(TextureAtlasSprite.class);
        for (String field : List.of("u1", "v1")) {
            var target = java.util.Arrays.stream(TextureAtlasSprite.class.getDeclaredFields()).filter(item -> item.getName().equals(field)).findFirst().orElseThrow();
            unsafe().putFloat(sprite, unsafe().objectFieldOffset(target), 1F);
        }
        for (String name : List.of("both.gltf", "tiled.gltf")) {
            var primitive = GltfModelManager.getInstance().requireModel(model(name).location()).primitives().get(0);
            var quads = GltfUnbakedGeometry.collect(sprite, false, java.util.Map.of(), output -> GltfBakedGeometry.bake(model(name).location(), primitive, new Matrix4f(), false, sprite, output));
            boolean both = name.startsWith("both");
            check(quads.size() == (both ? 2 : 1), name + " baked into " + quads.size() + " quads");
            float low = 9, high = -9;
            for (BakedQuad quad : quads) for (int vertex = 0; vertex < 4; vertex++) {
                float u = Float.intBitsToFloat(quad.getVertices()[vertex * 8 + 4]);
                low = Math.min(low, u);
                high = Math.max(high, u);
            }
            check(Math.abs(low - (both ? 0.25F : 0)) < 1e-4F && Math.abs(high - (both ? 0.75F : 1)) < 1e-4F, name + " samples " + low + " to " + high);
            if (both) check((byte) (quads.get(0).getVertices()[7] >> 16) == 127 && (byte) (quads.get(1).getVertices()[7] >> 16) == -127
                    && quads.get(0).getDirection() != quads.get(1).getDirection(), "The back side has no normal of its own");
        }
    }

    private static void blockStatesTurnModelsInPlace() {
        var turned = GltfUnbakedGeometry.placement(net.minecraft.client.resources.model.BlockModelRotation.X0_Y90, com.mojang.math.Transformation.identity())
                .transformPosition(new org.joml.Vector3f(0.2F, 0.5F, 0.7F));
        check(turned.distance(0.3F, 0.5F, 0.2F) < 1e-5F, "A turned block moved its model to " + turned);
        var mirrored = new com.mojang.math.Transformation(new org.joml.Vector3f(1, 0, 0), null, new org.joml.Vector3f(-1, 1, 1), null);
        var placed = GltfUnbakedGeometry.placement(net.minecraft.client.resources.model.BlockModelRotation.X0_Y0, mirrored).transformPosition(new org.joml.Vector3f(0.2F, 0.5F, 0.7F));
        check(placed.distance(0.8F, 0.5F, 0.7F) < 1e-5F, "The root transform moved a point to " + placed);
    }

    private static void facesOnTheEdgeHideBehindNeighbours() throws Exception {
        TextureAtlasSprite sprite = (TextureAtlasSprite) unsafe().allocateInstance(TextureAtlasSprite.class);
        var primitive = GltfModelManager.getInstance().requireModel(model("cube.gltf").location()).primitives().get(0);
        for (float size : new float[]{0.5F, 0.4F}) {
            var culled = new java.util.EnumMap<net.minecraft.core.Direction, List<BakedQuad>>(net.minecraft.core.Direction.class);
            for (var direction : net.minecraft.core.Direction.values()) culled.put(direction, new java.util.ArrayList<>());
            var root = new Matrix4f().translation(0.5F, 0.5F, 0.5F).scale(size, size, -size);
            var quads = GltfUnbakedGeometry.collect(sprite, false, culled, output -> GltfBakedGeometry.bake(model("cube.gltf").location(), primitive, root, true, sprite, output));
            check(quads.size() == (size == 0.5F ? 0 : 6), size + " leaves " + quads.size() + " open faces");
            if (size == 0.5F) culled.forEach((direction, faces) -> check(faces.size() == 1 && faces.get(0).getDirection() == direction, direction + " has " + faces.size() + " faces"));
        }
    }

    private static void mistypedReload(GltfRenderHarness h) {
        var manager = GltfModelManager.getInstance();
        var id = model("rde.gltf").location();
        try (var resources = new net.minecraft.server.packs.resources.MultiPackResourceManager(net.minecraft.server.packs.PackType.CLIENT_RESOURCES,
                List.of(TestPlatform.pack("test", h.pack)))) {
            check(!manager.reloadModel(id, resources, Runnable::run, Runnable::run).join().successful(), "A missing model was reloaded");
        }
        check(manager.getFailure(id).isEmpty(), "A mistyped id stays in the list of failed models");
    }
}
