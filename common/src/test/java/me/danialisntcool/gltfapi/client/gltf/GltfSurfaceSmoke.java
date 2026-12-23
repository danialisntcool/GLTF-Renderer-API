package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.systems.RenderSystem;
import me.danialisntcool.gltfapi.api.client.GltfApi;
import me.danialisntcool.gltfapi.api.client.GltfRenderContext;
import me.danialisntcool.gltfapi.api.client.GltfRenderMode;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Matrix4f;
import org.lwjgl.opengl.EXTTextureSRGBDecode;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static me.danialisntcool.gltfapi.client.gltf.GltfRenderHarness.check;
import static me.danialisntcool.gltfapi.client.gltf.GltfRenderHarness.model;

public final class GltfSurfaceSmoke {
    private static final int SIZE = 128;

    public static void verify() throws Exception {
        var problems = new ArrayList<String>();
        try (var h = new GltfRenderHarness(SIZE)) {
            write(h);
            h.reload();
            overlay(h, problems);
            cutoutAlpha(h, problems);
            mipColor(h, problems);
            coverage(h, problems);
            substitutes(h, problems);
            h.checkErrors("surface");
        }
        check(problems.isEmpty(), problems.toString());
        System.out.println("Overlay light, cutout alpha, linear mips, coverage and image substitutes passed");
    }

    private static void write(GltfRenderHarness h) throws Exception {
        for (String layer : List.of("", ",\"extensions\":{\"KHR_materials_clearcoat\":{\"clearcoatFactor\":0.01}}")) {
            var gray = new GltfFixture();
            gray.quad(gray.material("{\"pbrMetallicRoughness\":{\"baseColorFactor\":[0.2,0.2,0.2,1]}" + layer + "}"));
            gray.write(h.pack, layer.isEmpty() ? "gray.gltf" : "gray_layered.gltf");
            var mask = new GltfFixture();
            int texture = mask.texture(2, 2, 0xffffff99);
            mask.quad(mask.material("{\"alphaMode\":\"MASK\",\"pbrMetallicRoughness\":{\"baseColorTexture\":{\"index\":" + texture + "}}" + layer + "}"));
            mask.write(h.pack, layer.isEmpty() ? "mask.gltf" : "mask_layered.gltf");
        }
        int[] checker = new int[256 * 256], grass = new int[256 * 256];
        var random = new java.util.Random(7);
        for (int y = 0; y < 256; y++) for (int x = 0; x < 256; x++) {
            checker[y * 256 + x] = (x + y) % 2 == 0 ? -1 : 0xff;
            grass[y * 256 + x] = 0xffffff00 | (random.nextFloat() < 0.4F ? 255 : 0);
        }
        String unlit = ",\"extensions\":{\"KHR_materials_unlit\":{}}}";
        var fine = new GltfFixture();
        fine.quad(fine.material("{\"pbrMetallicRoughness\":{\"baseColorTexture\":{\"index\":" + fine.texture(256, 256, checker) + "}}" + unlit));
        fine.write(h.pack, "checker.gltf");
        var leaves = new GltfFixture();
        leaves.quad(leaves.material("{\"alphaMode\":\"MASK\",\"pbrMetallicRoughness\":{\"baseColorTexture\":{\"index\":"
                + leaves.texture(256, 256, grass) + "}}" + unlit));
        leaves.write(h.pack, "leaves.gltf");
        byte[] damaged = GltfFixture.png(64, 64, 0x10203040, -1, 7);
        Arrays.fill(damaged, 41, damaged.length, (byte) 0);
        String broken = "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(damaged);
        for (String slot : List.of("base", "emissive")) {
            var lost = new GltfFixture();
            lost.texture(1, 1, -1);
            lost.quad(lost.material(slot.equals("base") ? "{\"pbrMetallicRoughness\":{\"baseColorTexture\":{\"index\":0}}" + unlit
                    : "{\"pbrMetallicRoughness\":{\"baseColorFactor\":[0,0,0,1],\"metallicFactor\":0},\"emissiveFactor\":[1,1,1],\"emissiveTexture\":{\"index\":0}}"));
            var file = h.pack.resolve("assets/test/models/gltf/lost_" + slot + ".gltf");
            String image = slot.equals("base") ? broken : broken.replace("AAAAAAAAAAAA", "AAAAAAAAAAAB");
            java.nio.file.Files.writeString(file, lost.json().replaceAll("\"uri\":\"data:image[^\"]*\"", "\"uri\":\"" + image + "\""));
        }
    }

    private static GltfRenderContext at(GltfRenderHarness h, float z, int light, int overlay) {
        var base = h.context(new Matrix4f().translation(0, 0, z), GltfRenderOptions.DEFAULT, GltfRenderMode.NATIVE);
        return new GltfRenderContext(base.poseStack(), h.buffers, light, overlay, base.options()).withRenderMode(GltfRenderMode.NATIVE);
    }

    private static void overlay(GltfRenderHarness h, List<String> problems) {
        h.light.getPixels().setPixelRGBA(0, 0, 0xff000000);
        h.light.upload();
        int hurt = OverlayTexture.pack(0, true);
        for (String name : List.of("gray.gltf", "gray_layered.gltf")) {
            h.begin(0, 0, 0);
            GltfApi.render(model(name), at(h, -3, 0, hurt));
            float dark = h.pixel(0.5F, 0.5F)[0];
            h.begin(0, 0, 0);
            GltfApi.render(model(name), at(h, -3, 0x00f000f0, hurt));
            float lit = h.pixel(0.5F, 0.5F)[0];
            if (dark > 0.02F) problems.add(name + " overlay glows in the dark: " + dark);
            if (lit < 0.3F) problems.add(name + " lost its overlay in full light: " + lit);
        }
        h.light.getPixels().setPixelRGBA(0, 0, -1);
        h.light.upload();
    }

    private static void cutoutAlpha(GltfRenderHarness h, List<String> problems) {
        for (String name : List.of("mask.gltf", "mask_layered.gltf")) {
            h.begin(0, 0, 0);
            h.draw(name, new Matrix4f().translation(0, 0, -3));
            float alpha = h.pixel(0.5F, 0.5F)[3];
            if (alpha < 0.99F) problems.add(name + " wrote alpha " + alpha);
            h.begin(0, 0, 0);
            RenderSystem.setShaderColor(1, 1, 1, 0.5F);
            h.draw(name, new Matrix4f().translation(0, 0, -3));
            RenderSystem.setShaderColor(1, 1, 1, 1);
            alpha = h.pixel(0.5F, 0.5F)[3];
            if (Math.abs(alpha - 0.5F) > 0.01F) problems.add(name + " faded to alpha " + alpha);
        }
    }

    private static void mipColor(GltfRenderHarness h, List<String> problems) {
        h.begin(0, 0, 0);
        h.draw("checker.gltf", new Matrix4f().translation(0, 0, -12));
        float gray = h.pixel(0.5F, 0.5F)[0];
        // Half of the light is 0.735 once encoded. Averaging encoded values gives 0.5.
        if (Math.abs(gray - 0.735F) > 0.03F) problems.add("minified checker is " + gray);
        if (!GL.getCapabilities().GL_EXT_texture_sRGB_decode) return;
        var info = GltfModelManager.getInstance().requireModel(model("checker.gltf").location()).primitives().get(0).material().baseColorTexture();
        var texture = Minecraft.getInstance().getTextureManager().getTexture(info.texture());
        texture.setFilter(false, false);
        int skipped = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, EXTTextureSRGBDecode.GL_TEXTURE_SRGB_DECODE_EXT);
        h.begin(0, 0, 0);
        h.draw("checker.gltf", new Matrix4f().translation(0, 0, -12));
        texture.bind();
        int decoded = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, EXTTextureSRGBDecode.GL_TEXTURE_SRGB_DECODE_EXT);
        if (skipped != EXTTextureSRGBDecode.GL_SKIP_DECODE_EXT) problems.add("entity shaders read linear texels");
        if (decoded != EXTTextureSRGBDecode.GL_DECODE_EXT) problems.add("native shaders read encoded texels");
        if (Math.abs(h.pixel(0.5F, 0.5F)[0] - 0.735F) > 0.03F) problems.add("decode state did not return");
    }

    private static float covered(GltfRenderHarness h, float distance) {
        h.begin(0, 0, 0);
        h.draw("leaves.gltf", new Matrix4f().translation(0, 0, -distance));
        int filled = 0, total = 0;
        try (var image = h.image()) {
            float half = SIZE * 0.5F / (float) Math.tan(Math.toRadians(22.5)) / distance * 0.9F;
            for (int y = (int) (SIZE / 2F - half); y < SIZE / 2F + half; y++) for (int x = (int) (SIZE / 2F - half); x < SIZE / 2F + half; x++) {
                if (x < 0 || y < 0 || x >= SIZE || y >= SIZE) continue;
                total++;
                if ((image.getPixelRGBA(x, y) & 255) > 100) filled++;
            }
        }
        return (float) filled / total;
    }

    private static void coverage(GltfRenderHarness h, List<String> problems) {
        float near = covered(h, 1), middle = covered(h, 8), far = covered(h, 20);
        if (middle < near * 0.6F || far < near * 0.6F) problems.add("cutout coverage " + near + ", " + middle + ", " + far);
    }

    private static void substitutes(GltfRenderHarness h, List<String> problems) {
        for (String slot : List.of("base", "emissive")) {
            var handle = model("lost_" + slot + ".gltf");
            if (GltfApi.loadFailure(handle).isPresent()) {
                problems.add(slot + " image removed the model: " + GltfApi.loadFailure(handle).get());
                continue;
            }
            h.begin(0, 1, 0);
            h.draw("lost_" + slot + ".gltf", new Matrix4f().translation(0, 0, -3));
            float[] left = h.pixel(0.4F, 0.4F), right = h.pixel(0.6F, 0.4F);
            if (slot.equals("base") && !(Math.max(left[0], right[0]) > 0.9F && Math.min(left[0], right[0]) < 0.1F && left[1] + right[1] < 0.1F))
                problems.add("no checkerboard: " + Arrays.toString(left) + Arrays.toString(right));
            if (slot.equals("emissive") && (left[1] > 0.4F || left[0] > 0.4F)) problems.add("lost emission map glows: " + Arrays.toString(left));
        }
    }
}
