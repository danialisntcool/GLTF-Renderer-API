package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.NativeImage;
import me.danialisntcool.gltfapi.api.client.*;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

import static me.danialisntcool.gltfapi.client.gltf.GltfRenderHarness.check;
import static me.danialisntcool.gltfapi.client.gltf.GltfRenderHarness.model;

public final class GltfPartMergeSmoke {
    private static final int CUBES = 36;

    static GltfFixture machine(boolean window) {
        var random = new Random(5);
        var f = new GltfFixture();
        int texture = f.texture(4, 4, 0xff4040ff, 0x40ff40ff, 0x4040ffff, 0xffff40ff, 0xffffffff, 0x303030ff);
        int bump = f.texture(2, 2, 0x8080ffff, 0xb080e0ff, 0x80b0e0ff, 0x8080ffff);
        int skin = f.material("{\"name\":\"skin\",\"pbrMetallicRoughness\":{\"metallicFactor\":0,\"roughnessFactor\":0.7,\"baseColorTexture\":{\"index\":" + texture + "}}}");
        int metal = f.material("{\"name\":\"metal\",\"pbrMetallicRoughness\":{\"metallicFactor\":0.8,\"roughnessFactor\":0.3,\"baseColorFactor\":[0.9,0.6,0.3,1]},\"normalTexture\":{\"index\":" + bump + "}}");
        int glass = f.material("{\"alphaMode\":\"BLEND\",\"pbrMetallicRoughness\":{\"baseColorFactor\":[0.2,0.5,1,0.4]}}");
        // 0 spins, 1 is stretched while it moves, 2 is mirrored and moves, 3 never moves.
        StringBuilder[] children = new StringBuilder[4];
        for (int bone = 0; bone < 4; bone++) children[bone] = new StringBuilder();
        for (int cube = 0; cube < CUBES; cube++) children[cube % 4].append(children[cube % 4].isEmpty() ? "" : ",").append(4 + cube);
        String[] at = {"\"translation\":[-1.2,0.8,0]", "\"translation\":[1.2,0.8,0]", "\"translation\":[-1.2,-0.9,0],\"scale\":[-1,1,1]", "\"translation\":[1.2,-0.9,0]"};
        for (int bone = 0; bone < 4; bone++) f.node("{\"name\":\"bone" + bone + "\"," + at[bone] + ",\"children\":[" + children[bone] + "]}");
        for (int cube = 0; cube < CUBES; cube++) {
            float angle = random.nextFloat() * 1.4F, size = 0.12F + random.nextFloat() * 0.12F;
            f.node(String.format(Locale.ROOT, "{\"name\":\"cube%d\",\"mesh\":%d,\"translation\":[%f,%f,%f],\"rotation\":[%f,0,0,%f],\"scale\":[%f,%f,%f]}", cube,
                    (cube % 5 == 4 ? f.sphere(metal, 1, 6) : f.box(cube == 7 && window ? glass : skin)).mesh(), random.nextFloat() - 0.5F, random.nextFloat() - 0.5F, random.nextFloat() - 0.5F,
                    Math.sin(angle / 2), Math.cos(angle / 2), cube % 6 == 5 ? -size : size, size * 1.5F, size));
        }
        int clock = f.accessor(5126, "SCALAR", 0, 1), turn = f.accessor(5126, "VEC4", 0, 0, 0, 1, 0, 0.7071068F, 0, 0.7071068F);
        int stretch = f.accessor(5126, "VEC3", 1, 1, 1, 0.5F, 1.8F, 1), slide = f.accessor(5126, "VEC3", -1.2F, -0.9F, 0, -0.9F, -0.5F, 0.4F);
        return f.extra("\"animations\":[{\"name\":\"Move\",\"samplers\":[{\"input\":%d,\"output\":%d},{\"input\":%d,\"output\":%d},{\"input\":%d,\"output\":%d}],".formatted(clock, turn, clock, stretch, clock, slide)
                + "\"channels\":[{\"sampler\":0,\"target\":{\"node\":0,\"path\":\"rotation\"}},{\"sampler\":1,\"target\":{\"node\":1,\"path\":\"scale\"}},{\"sampler\":2,\"target\":{\"node\":2,\"path\":\"translation\"}}]}]")
                .extra("\"scenes\":[{\"name\":\"All\",\"nodes\":[0,1,2,3]},{\"name\":\"Half\",\"nodes\":[1,3]}]");
    }

    public static void verify() throws Exception {
        try (var h = new GltfRenderHarness(256)) {
            machine(true).write(h.pack, "machine.gltf");
            machine(false).write(h.pack, "plain.gltf");
            h.reload();
            var turned = new GltfNodeRotationOffsets().set("cube9", new Quaternionf().rotateZ(0.8F)).set("bone3", new Quaternionf().rotateY(0.5F));
            var hidden = GltfNodeOverrides.builder().hide("cube0").hideTree("bone1").translate("cube14", 0.3F, 0, 0).scale("cube2", 1, 2.5F, 1).build();
            var flipped = GltfNodeOverrides.builder().scale("bone0", -1, 1, 1).build();
            var moving = GltfRenderOptions.DEFAULT.withAnimation("Move", 0.6F);
            Map<String, GltfRenderOptions> looks = new LinkedHashMap<>();
            looks.put("rest", GltfRenderOptions.DEFAULT);
            looks.put("moving", moving);
            looks.put("other scene", moving.withScene("Half"));
            looks.put("dissolving", moving.withDissolve(0.5F));
            looks.put("painted", moving.withAppearance(GltfAppearance.DEFAULT.material("skin", GltfMaterialOverride.NONE.tint(0.2F, 0.9F, 0.4F, 1))));
            looks.put("see-through", moving.withAppearance(GltfAppearance.DEFAULT.all(GltfMaterialOverride.NONE.tint(1, 1, 1, 0.5F))));
            looks.put("turned", moving.withNodeRotationOffsets(turned));
            looks.put("hidden", moving.withNodes(hidden));
            looks.put("flipped", moving.withNodes(flipped));
            looks.put("moving again", moving);
            StringBuilder report = new StringBuilder();
            for (var look : looks.entrySet()) {
                for (boolean world : new boolean[]{false, true}) {
                    GltfClientConfig.MERGE_PARTS.set(false);
                    long separate = GltfRenderMetrics.snapshot().draws();
                    NativeImage expected = picture(h, look.getValue(), world);
                    separate = GltfRenderMetrics.snapshot().draws() - separate;
                    GltfClientConfig.MERGE_PARTS.set(true);
                    // The first frame after an edit still uses the old meshes.
                    for (int frame = 0; frame < 3; frame++) {
                        long draws = GltfRenderMetrics.snapshot().draws();
                        try (NativeImage actual = picture(h, look.getValue(), world)) {
                            draws = GltfRenderMetrics.snapshot().draws() - draws;
                            double delta = GltfRenderHarness.difference(expected, actual);
                            int wrong = wrongPixels(expected, actual);
                            check(delta < 0.05 && wrong <= 12, look.getKey() + ", world " + world + ", frame " + frame + ": merged parts differ by " + delta + ", " + wrong + " wrong pixels");
                            if (frame == 2) check(look.getKey().equals("flipped") || look.getKey().equals("see-through") || draws * 3 < separate,
                                    look.getKey() + " needs " + draws + " draws instead of " + separate);
                        }
                        if (frame == 2 && world) report.append(' ').append(look.getKey()).append(' ').append(separate).append("->").append(draws).append(',');
                    }
                    expected.close();
                }
            }
            tintedCopiesShareTheirDraws(h);
            h.checkErrors("merged parts");
            System.out.println("Merged parts match separate parts, draws:" + report);
        } finally {
            GltfClientConfig.MERGE_PARTS.set(true);
        }
    }

    private static void tintedCopiesShareTheirDraws(GltfRenderHarness h) {
        NativeImage[] images = new NativeImage[2];
        long draws = 0;
        for (int path = 0; path < 2; path++) {
            h.begin(0.2F, 0.2F, 0.2F);
            if (path == 1) GltfWorldQueue.begin(new Matrix4f(), net.minecraft.world.phys.Vec3.ZERO);
            draws = GltfRenderMetrics.snapshot().draws();
            for (int copy = 0; copy < 20; copy++) {
                var look = GltfAppearance.DEFAULT.all(GltfMaterialOverride.NONE.tint(copy / 20F, 1 - copy / 25F, copy % 3 / 3F, 1));
                if (copy % 4 == 0) look = look.material("metal", GltfMaterialOverride.NONE.emissive(0.1F, 0.2F, 0.1F));
                var context = h.context(new Matrix4f().translation((copy % 5 - 2) * 1.4F, (copy / 5 - 1.5F) * 1.4F, -10).rotateY(copy).scale(0.5F),
                        GltfRenderOptions.DEFAULT.withAppearance(look), GltfRenderMode.NATIVE);
                if (path == 0) GltfApi.render(model("plain.gltf"), context); else GltfApi.renderWorld(model("plain.gltf"), context);
            }
            if (path == 1) {
                GltfWorldQueue.finish();
                GltfWorldQueue.endBlends();
            }
            draws = GltfRenderMetrics.snapshot().draws() - draws;
            images[path] = h.image();
        }
        double delta = GltfRenderHarness.difference(images[0], images[1]);
        int wrong = wrongPixels(images[0], images[1]);
        for (NativeImage image : images) image.close();
        check(delta < 0.3 && wrong <= 12, "Tinted copies differ from tinted materials by " + delta + ", " + wrong + " wrong pixels");
        check(draws <= 12, "Twenty tints need " + draws + " draws");
        System.out.println("Merged parts with twenty tints need " + draws + " draws, difference " + delta);
    }

    private static NativeImage picture(GltfRenderHarness h, GltfRenderOptions options, boolean world) {
        h.begin(0.2F, 0.2F, 0.2F);
        if (world) GltfWorldQueue.begin(new Matrix4f(), net.minecraft.world.phys.Vec3.ZERO);
        for (int copy = 0; copy < 3; copy++) {
            var context = h.context(new Matrix4f().translation((copy - 1) * 2.6F, copy - 1, -9).rotateY(copy * 0.9F).rotateX(0.4F), options, GltfRenderMode.NATIVE);
            if (world) GltfApi.renderWorld(model("machine.gltf"), context); else GltfApi.render(model("machine.gltf"), context);
        }
        if (world) {
            GltfWorldQueue.finish();
            GltfWorldQueue.endBlends();
        }
        return h.image();
    }

    // Rounding moves an edge by a pixel at most, so only clearly different pixels count.
    private static int wrongPixels(NativeImage a, NativeImage b) {
        int wrong = 0;
        for (int y = 0; y < a.getHeight(); y++) for (int x = 0; x < a.getWidth(); x++) {
            int p = a.getPixelRGBA(x, y), q = b.getPixelRGBA(x, y), largest = 0;
            for (int shift = 0; shift < 24; shift += 8) largest = Math.max(largest, Math.abs((p >>> shift & 255) - (q >>> shift & 255)));
            if (largest > 24) wrong++;
        }
        return wrong;
    }
}
