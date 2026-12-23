package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import me.danialisntcool.gltfapi.api.client.GltfAppearance;
import me.danialisntcool.gltfapi.api.client.GltfMaterialOverride;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

import static me.danialisntcool.gltfapi.client.gltf.GltfRenderHarness.check;

public final class GltfPackInstancingSmoke {
    private static final int COPIES = 8;

    public static void verify() throws Exception {
        try (var h = new GltfRenderHarness(256);
             var shader = new ShaderInstance(h.resources, ResourceLocation.fromNamespaceAndPath("gltf_renderer_api", "gltf_pack_test"), DefaultVertexFormat.NEW_ENTITY);
             var rig = GltfGpuAnimationSmoke.rig()) {
            GltfPartMergeSmoke.machine(false).write(h.pack, "machine.gltf");
            var machine = h.reload().findModel(ResourceLocation.fromNamespaceAndPath("test", "models/gltf/machine.gltf"));
            rig.upload();
            RenderSystem.setShaderTexture(0, machine.primitives().get(0).material().baseColorTexture().texture());
            GltfPackProgram program = null;
            for (long end = System.nanoTime() + 20_000_000_000L; program == null && System.nanoTime() < end; Thread.sleep(5)) {
                program = GltfPackProgram.of(shader);
                check(GltfPackProgram.available(), "The pack program could not be built");
            }
            check(program != null, "The pack program never finished");
            for (GltfModel model : new GltfModel[]{machine, rig}) {
                NativeImage[] images = new NativeImage[3];
                long[] draws = new long[3];
                for (int path = 0; path < 3; path++) {
                    h.begin(0.1F, 0.1F, 0.1F);
                    RenderSystem.setShaderColor(1, 0.9F, 0.8F, 1);
                    draws[path] = GltfRenderMetrics.snapshot().draws();
                    // Twice with the copy, so values that changed in between have to reach it.
                    if (path > 0) RenderSystem.setShaderColor(path == 1 ? 0.2F : 1, 0.9F, 0.8F, 1);
                    crowd(model, shader, path == 0 ? null : program, h);
                    draws[path] = GltfRenderMetrics.snapshot().draws() - draws[path];
                    images[path] = h.image();
                }
                RenderSystem.setShaderColor(1, 1, 1, 1);
                double delta = GltfRenderHarness.difference(images[0], images[2]);
                check(delta < 0.05, "Copies differ from single draws by " + delta);
                double changed = GltfRenderHarness.difference(images[0], images[1]);
                check(changed > 0.02 && changed > delta * 5, "A changed value did not reach the copy: " + changed);
                check(draws[2] * 3 < draws[0], "Copies were not drawn together: " + draws[2] + " draws instead of " + draws[0]);
                System.out.println("Pack programs draw copies together: " + draws[0] + "->" + draws[2] + " draws, difference " + delta);
                for (NativeImage image : images) image.close();
            }
            h.checkErrors("pack instancing");
        }
    }

    private static void crowd(GltfModel model, ShaderInstance shader, GltfPackProgram program, GltfRenderHarness h) {
        RenderSystem.enableDepthTest();
        RenderSystem.enableCull();
        for (int copy = 0; copy < COPIES; copy++) {
            var options = GltfRenderOptions.DEFAULT.withAnimation("Move", copy / (float) COPIES);
            if (copy % 3 == 1) options = options.withAppearance(GltfAppearance.DEFAULT.all(GltfMaterialOverride.NONE.tint(0.9F, copy / 10F, 0.05F, 1)));
            var state = model.renderState(options);
            int tint = program == null ? 0 : model.copyTint(options);
            check(program == null || tint != 0 == (copy % 3 == 1), "The tint is not sent with the copy");
            Matrix4f pose = new Matrix4f().translation((copy % 4 - 1.5F) * 2.2F, copy / 4 * 3 - 1.5F, -10).rotateY(copy * 0.7F).scale(copy == 5 ? -0.8F : 0.8F, 0.8F, 0.8F);
            int light = copy % 2 == 0 ? 240 | 240 << 16 : 120 | 60 << 16, overlay = copy == 3 ? 5 : 0;
            for (GltfPrimitive part : program == null ? model.parts(options, state) : model.untintedParts(options, state)) {
                if (part.material().blends(false) || !model.visible(part, state)) continue;
                Matrix4f place = GltfModel.place(part, state), all = new Matrix4f(pose).mul(place);
                boolean mirrored = model.mirrored(part, state, place) ^ copy == 5;
                if (program == null) GltfShaderGeometryCache.draw(model, state, part, all, light, overlay, shader, mirrored);
                else GltfPackBatch.add(program, shader, model, state, part, all, light, overlay, mirrored, tint);
            }
        }
        if (program != null) GltfPackBatch.flush(program, shader);
        h.checkErrors("pack crowd");
    }
}
