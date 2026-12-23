package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.platform.Platform;
import com.mojang.blaze3d.systems.RenderSystem;
import me.danialisntcool.gltfapi.api.client.*;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import java.util.List;

import static me.danialisntcool.gltfapi.client.gltf.GltfRenderHarness.*;
import static me.danialisntcool.gltfapi.api.client.GltfRenderOptions.DEFAULT;

public final class GltfRenderRegressionSmoke {
    public static void verify() throws Exception {
        try (var rig = GltfGpuAnimationSmoke.rig()) {
            var state = rig.renderState(DEFAULT.withAnimation("Move", 0));
            var part = rig.primitives().get(0);
            float distance = GltfRenderer.primitiveDistanceSquared(rig, state, part,
                    new Matrix4f(), new Matrix4f().translation(4, 0, 0));
            check(Math.abs(distance - 2.25f) < 0.001f, "sort center ignored skin or morph");
        }
        try (var h = new GltfRenderHarness(64)) {
            quad(h, "red", "1,0,0,1", false);
            quad(h, "half", "1,0,0,0.5", true);
            quad(h, "empty", "1,0,0,0", true);
            quad(h, "blue", "0,0,1,0.5", true);
            quad(h, "green", "0,1,0,1", false);
            quad(h, "gray", "0.2,0.2,0.2,1", false);
            var parts = new GltfFixture();
            parts.quad(parts.material("{}"));
            parts.quad(parts.material("{\"alphaMode\":\"BLEND\"}"));
            parts.write(h.pack, "mixed.gltf");
            var manager = h.reload();
            var results = new java.util.ArrayList<String>();
            Platform.pushModelView();
            try {
                RenderSystem.getModelViewStack().translate(-8, 0, -4);
                RenderSystem.applyModelViewMatrix();
                var request = new GltfRenderRequest(model("red.gltf"),
                        h.context(new Matrix4f().translation(8, 0, 0), DEFAULT, GltfRenderMode.NATIVE));
                for (int path = 0; path < 3; path++) {
                    h.begin(0, 0, 0);
                    if (path == 0) GltfApi.render(request.model(), request.context());
                    if (path == 1) GltfApi.renderBatch(List.of(request));
                    if (path == 2) {
                        GltfWorldQueue.begin(new Matrix4f(), Vec3.ZERO);
                        GltfApi.renderWorld(request.model(), request.context());
                        GltfWorldQueue.finish();
                    }
                    if (h.pixel(0.5f, 0.5f)[0] < 0.9f) results.add("missing model-view path " + path);
                }
            } finally {
                Platform.popModelView();
                GltfWorldQueue.reset();
            }
            h.begin(0, 0, 0);
            h.draw("half.gltf", new Matrix4f().translation(0, 0, -3));
            h.draw("green.gltf", new Matrix4f().translation(0, 0, -4));
            if (h.pixel(0.5f, 0.5f)[1] > 0.1f) results.add("opaque draw overwrote blend");
            h.begin(0, 0, 0);
            h.draw("empty.gltf", new Matrix4f().translation(0, 0, -3));
            h.draw("green.gltf", new Matrix4f().translation(0, 0, -4));
            if (h.pixel(0.5f, 0.5f)[1] < 0.9f) results.add("empty blend wrote depth");
            h.begin(0, 0, 0);
            var front = new GltfRenderRequest(model("half.gltf"), h.context(new Matrix4f().translation(0, 0, -3),
                    DEFAULT, GltfRenderMode.NATIVE));
            var back = new GltfRenderRequest(model("green.gltf"), h.context(new Matrix4f().translation(0, 0, -4),
                    DEFAULT, GltfRenderMode.NATIVE));
            GltfApi.renderBatch(List.of(front, back));
            float[] mixed = h.pixel(0.5f, 0.5f);
            if (Math.abs(mixed[0] - 0.5f) > 0.01f || Math.abs(mixed[1] - 0.5f) > 0.01f)
                results.add("batch did not composite over opaque background");
            var blue = new GltfRenderRequest(model("blue.gltf"), h.context(new Matrix4f().translation(0, 0, -3.5f),
                    DEFAULT, GltfRenderMode.NATIVE));
            for (var order : List.of(List.of(front, blue, back), List.of(back, blue, front))) {
                h.begin(0, 0, 0);
                GltfApi.renderBatch(order);
                mixed = h.pixel(0.5f, 0.5f);
                if (Math.abs(mixed[0] - 0.5f) > 0.01f || Math.abs(mixed[1] - 0.25f) > 0.01f
                        || Math.abs(mixed[2] - 0.25f) > 0.01f) results.add("overlapping blends in wrong order");
            }
            h.begin(0, 0, 0);
            GltfWorldQueue.begin(new Matrix4f(), Vec3.ZERO);
            GltfApi.render(front.model(), front.context());
            GltfWorldQueue.finish();
            GltfApi.render(back.model(), back.context());
            GltfWorldQueue.endBlends();
            mixed = h.pixel(0.5f, 0.5f);
            if (Math.abs(mixed[0] - 0.5f) > 0.01f || Math.abs(mixed[1] - 0.5f) > 0.01f)
                results.add("world blend did not preserve later background");
            nested(h, front, back, results);
            h.begin(0, 0, 0);
            h.draw("gray.gltf", new Matrix4f().translation(0, 0, -3));
            float pbr = h.pixel(0.5f, 0.5f)[0];
            var primitive = manager.requireModel(model("gray.gltf").location()).primitives().get(0);
            var data = GltfStreamWriter.indexed(primitive, primitive.baseGeometry(), new Matrix4f(), new Matrix3f(), 0, 0, false);
            float encoded = (data.get(12) & 255) / 255f;
            if (Math.abs(pbr - 0.485f) > 0.01f || Math.abs(encoded - pbr) > 0.01f)
                results.add("PBR " + pbr + " vs compatible " + encoded);
            var sprite = (net.minecraft.client.renderer.texture.TextureAtlasSprite) unsafe().allocateInstance(net.minecraft.client.renderer.texture.TextureAtlasSprite.class);
            var quads = GltfUnbakedGeometry.collect(sprite, false, java.util.Map.of(),
                    output -> GltfBakedGeometry.bake(model("gray.gltf").location(), primitive, new Matrix4f(), false, sprite, output));
            float bakedRed = (quads.get(0).getVertices()[3] & 255) / 255f;
            if (Math.abs(bakedRed - pbr) > 0.01f) results.add("Baked color " + bakedRed);
            h.begin(0, 0, 0);
            var request = new GltfRenderRequest(model("mixed.gltf"),
                    h.context(new Matrix4f().translation(0, 0, -3), DEFAULT, GltfRenderMode.NATIVE));
            var before = GltfRenderMetrics.snapshot();
            GltfApi.renderBatch(List.of(request, request, request));
            var delta = GltfRenderMetrics.snapshot().minus(before);
            if (delta.instancedDraws() != 1 || delta.draws() != 4) results.add("mixed parts lost batching " + delta);
            GltfMaterialCacheSmoke.verify(h, results);
            h.checkErrors("model-view and blend");
            check(results.isEmpty(), results.toString());
            System.out.println("Model-view, transparent depth and compatible color passed");
        }
    }

    private static void nested(GltfRenderHarness h, GltfRenderRequest front, GltfRenderRequest back, List<String> results) {
        var mirror = new com.mojang.blaze3d.pipeline.TextureTarget(16, 16, true, false);
        try {
            h.begin(0, 0, 0);
            GltfWorldQueue.begin(new Matrix4f(), Vec3.ZERO);
            GltfApi.renderWorld(back.model(), back.context());
            GltfApi.renderWorld(front.model(), front.context());
            mirror.setClearColor(0, 0, 0, 1);
            mirror.clear(false);
            mirror.bindWrite(true);
            var projection = new Matrix4f().perspective(0.1F, 1, 0.05F, 10);
            RenderSystem.setProjectionMatrix(projection, com.mojang.blaze3d.vertex.VertexSorting.DISTANCE_TO_ORIGIN);
            GltfWorldQueue.begin(new Matrix4f().rotationY((float) Math.PI), Vec3.ZERO);
            if (GltfFrame.viewportHeight() != 16) results.add("level of detail kept the outer viewport");
            GltfWorldQueue.finish();
            GltfWorldQueue.endBlends();
            if (!projection.equals(RenderSystem.getProjectionMatrix())) results.add("nested projection was lost");
            if (h.pixel(0.05F, 0.05F)[0] + h.pixel(0.05F, 0.05F)[1] > 0.01F) results.add("outer models were drawn into the nested view");
            h.canvas.bindWrite(true);
            float[] mixed = h.pixel(0.5F, 0.5F);
            if (Math.abs(mixed[0] - 0.5F) > 0.01F || Math.abs(mixed[1] - 0.5F) > 0.01F)
                results.add("a nested level dropped the outer queue " + java.util.Arrays.toString(mixed));
        } finally {
            GltfWorldQueue.reset();
            mirror.destroyBuffers();
            h.canvas.bindWrite(true);
        }
    }

    private static void quad(GltfRenderHarness h, String name, String rgba, boolean blend) throws Exception {
        var f = new GltfFixture();
        int material = f.material("{\"pbrMetallicRoughness\":{\"baseColorFactor\":[" + rgba + "]},"
                + (blend ? "\"alphaMode\":\"BLEND\"," : "") + "\"extensions\":{\"KHR_materials_unlit\":{}}}");
        f.quad(material).write(h.pack, name + ".gltf");
    }
}
