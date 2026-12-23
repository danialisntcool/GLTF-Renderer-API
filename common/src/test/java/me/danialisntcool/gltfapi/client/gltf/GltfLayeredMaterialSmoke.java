package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexSorting;
import me.danialisntcool.gltfapi.api.client.GltfApi;
import me.danialisntcool.gltfapi.api.client.GltfAppearance;
import me.danialisntcool.gltfapi.api.client.GltfMaterialOverride;
import me.danialisntcool.gltfapi.api.client.GltfRenderMode;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import me.danialisntcool.gltfapi.api.client.GltfRenderRequest;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import java.util.List;

import static me.danialisntcool.gltfapi.client.gltf.GltfRenderHarness.check;
import static me.danialisntcool.gltfapi.client.gltf.GltfRenderHarness.difference;

public final class GltfLayeredMaterialSmoke {
    private static final GltfRenderOptions DEFAULT = GltfRenderOptions.DEFAULT;
    private static final String PAINT = "\"pbrMetallicRoughness\":{\"baseColorFactor\":[0.5,0.02,0.02,1],\"metallicFactor\":0,\"roughnessFactor\":0.7}";
    private static final String GLASS = "\"pbrMetallicRoughness\":{\"metallicFactor\":0,\"roughnessFactor\":%s}";

    private GltfLayeredMaterialSmoke() {
    }

    private static String layer(String core, String extensions) {
        return "{" + core + ",\"extensions\":{" + extensions + "}}";
    }

    private static Matrix4f at(float x, float y, float z) {
        return new Matrix4f().translation(x, y, z);
    }

    public static void verify() throws Exception {
        try (var harness = new GltfRenderHarness(256)) {
            writeModels(harness);
            harness.reload();
            defaultsMatchTheBaseShader(harness);
            normalMapsPointUp(harness);
            negativeScaleKeepsFrontFaces(harness);
            additionalUvSets(harness);
            layersChangeTheirOwnTerm(harness);
            transmission(harness);
            variantsStayIndependent(harness);
            guiAndFallback(harness);
            stateIsRestored(harness);
            gallery(harness);
            harness.checkErrors("Layered material");
        }
    }

    private static void writeModels(GltfRenderHarness harness) throws Exception {
        for (var entry : List.of(
                List.of("paint", "{" + PAINT + "}"),
                List.of("paint_neutral", layer(PAINT, "\"KHR_materials_ior\":{\"ior\":1.5000001}")),
                List.of("paint_coated", layer(PAINT, "\"KHR_materials_clearcoat\":{\"clearcoatFactor\":1,\"clearcoatRoughnessFactor\":0.03}")),
                List.of("cloth", layer("\"pbrMetallicRoughness\":{\"baseColorFactor\":[0.05,0.03,0.12,1],\"metallicFactor\":0}",
                        "\"KHR_materials_sheen\":{\"sheenColorFactor\":[0.9,0.7,1],\"sheenRoughnessFactor\":0.35}")),
                List.of("cloth_plain", "{\"pbrMetallicRoughness\":{\"baseColorFactor\":[0.05,0.03,0.12,1],\"metallicFactor\":0}}"),
                List.of("matte", layer(PAINT, "\"KHR_materials_specular\":{\"specularFactor\":0}")),
                List.of("dense", layer(PAINT, "\"KHR_materials_ior\":{\"ior\":2.4}")),
                List.of("glow", layer("\"emissiveFactor\":[0.1,0.02,0]", "\"KHR_materials_emissive_strength\":{\"emissiveStrength\":5}")),
                List.of("glow_plain", "{\"emissiveFactor\":[0.1,0.02,0]}"),
                List.of("glass", layer(GLASS.formatted("0"), "\"KHR_materials_transmission\":{\"transmissionFactor\":1}")),
                List.of("glass_rough", layer(GLASS.formatted("0.6"), "\"KHR_materials_transmission\":{\"transmissionFactor\":1}")),
                List.of("glass_low_index", layer(GLASS.formatted("0.6"), "\"KHR_materials_ior\":{\"ior\":1.05},\"KHR_materials_transmission\":{\"transmissionFactor\":1}")),
            List.of("glass_thin", layer(GLASS.formatted("0"), volume(0.25F))),
                List.of("glass_thick", layer(GLASS.formatted("0"), volume(2))))) {
            var fixture = new GltfFixture();
            fixture.sphere(fixture.material(entry.get(1)), 1, 32).write(harness.pack, entry.get(0) + ".gltf");
            fixture = new GltfFixture();
            fixture.quad(fixture.material(entry.get(1))).write(harness.pack, entry.get(0) + "_quad.gltf");
        }
        var background = new GltfFixture();
        int stripes = background.texture(8, 1, 0xff2020ff, 0xff2020ff, 0x20ff20ff, 0x20ff20ff, 0x3040ffff, 0x3040ffff, 0xffffffff, 0xffffffff);
        background.quad(background.material("{\"pbrMetallicRoughness\":{\"baseColorTexture\":{\"index\":" + stripes
                + "}},\"extensions\":{\"KHR_materials_unlit\":{}}}"), 3, false).write(harness.pack, "background.gltf");

        for (boolean mirrored : new boolean[]{false, true}) {
            for (boolean tangents : new boolean[]{false, true}) writeNormalQuad(harness, mirrored, tangents);
        }

        var sets = new GltfFixture();
        int split = sets.texture(2, 1, 0xff0000ff, 0x00ff00ff);
        int material = sets.material("{\"pbrMetallicRoughness\":{\"baseColorTexture\":{\"index\":" + split
                + ",\"texCoord\":3}},\"extensions\":{\"KHR_materials_unlit\":{}}}");
        sets.primitive("\"POSITION\":%d,\"TEXCOORD_0\":%d,\"TEXCOORD_3\":%d".formatted(
                sets.accessor(5126, "VEC3", -1, -1, 0, 1, -1, 0, 1, 1, 0, -1, 1, 0),
                sets.accessor(5126, "VEC2", 0.25F, 0.5F, 0.25F, 0.5F, 0.25F, 0.5F, 0.25F, 0.5F),
                sets.accessor(5126, "VEC2", 0.75F, 0.5F, 0.75F, 0.5F, 0.75F, 0.5F, 0.75F, 0.5F)),
                sets.accessor(5125, "SCALAR", 0, 1, 2, 0, 2, 3), material).write(harness.pack, "uv3.glb");

        var variants = new GltfFixture().require("KHR_materials_variants");
        int paint = variants.material("{" + PAINT + "}");
        variants.material(layer(PAINT, "\"KHR_materials_clearcoat\":{\"clearcoatFactor\":1,\"clearcoatRoughnessFactor\":0.03}"));
        variants.material(layer(GLASS.formatted("0"), "\"KHR_materials_transmission\":{\"transmissionFactor\":1}"));
        variants.sphere(paint, 1, 24);
        String json = variants.extra("\"extensions\":{\"KHR_materials_variants\":{\"variants\":[{\"name\":\"Coated\"},{\"name\":\"Glass\"}]}}").json()
                .replace("\"material\":0}", "\"material\":0,\"extensions\":{\"KHR_materials_variants\":{\"mappings\":["
                        + "{\"material\":1,\"variants\":[0]},{\"material\":2,\"variants\":[1]}]}}}");
        java.nio.file.Files.writeString(harness.pack.resolve("assets/test/models/gltf/variants.gltf"), json);
    }

    private static String volume(float thickness) {
        return "\"KHR_materials_transmission\":{\"transmissionFactor\":1},\"KHR_materials_volume\":{\"thicknessFactor\":" + thickness
                + ",\"attenuationDistance\":1,\"attenuationColor\":[0.2,0.8,0.3]},\"KHR_materials_ior\":{\"ior\":1.33}";
    }

    private static void writeNormalQuad(GltfRenderHarness harness, boolean mirrored, boolean tangents) throws Exception {
        var fixture = new GltfFixture();
        // Tilts the surface toward the top of the image.
        int map = fixture.texture(1, 1, 0x80daffff);
        int material = fixture.material("{\"normalTexture\":{\"index\":" + map
                + "},\"pbrMetallicRoughness\":{\"metallicFactor\":0,\"roughnessFactor\":0.9}}");
        float left = mirrored ? 1 : 0;
        float side = mirrored ? -1 : 1;
        String attributes = "\"POSITION\":%d,\"NORMAL\":%d,\"TEXCOORD_0\":%d".formatted(
                fixture.accessor(5126, "VEC3", -1, -1, 0, 1, -1, 0, 1, 1, 0, -1, 1, 0),
                fixture.accessor(5126, "VEC3", 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1),
                fixture.accessor(5126, "VEC2", left, 1, 1 - left, 1, 1 - left, 0, left, 0));
        if (tangents) attributes += ",\"TANGENT\":" + fixture.accessor(5126, "VEC4",
                side, 0, 0, side, side, 0, 0, side, side, 0, 0, side, side, 0, 0, side);
        fixture.primitive(attributes, fixture.accessor(5125, "SCALAR", 0, 1, 2, 0, 2, 3), material)
                .write(harness.pack, "normal_" + mirrored + "_" + tangents + ".gltf");
    }

    private static void defaultsMatchTheBaseShader(GltfRenderHarness harness) {
        harness.begin(0.1F, 0.1F, 0.1F);
        harness.draw("paint.gltf", at(0, 0, -3.5F));
        try (NativeImage base = harness.image()) {
            harness.begin(0.1F, 0.1F, 0.1F);
            harness.draw("paint_neutral.gltf", at(0, 0, -3.5F));
            try (NativeImage extended = harness.image()) {
                check(model("paint_neutral.gltf").primitives().get(0).extended(), "Neutral layer did not select the extended shader");
                double delta = difference(base, extended);
                check(delta < 0.05, "Extended shader changed a default material by " + delta);
            }
            harness.begin(0.1F, 0.1F, 0.1F);
            harness.drawBuffered("paint_neutral.gltf", at(0, 0, -3.5F), DEFAULT);
            try (NativeImage buffered = harness.image()) {
                double delta = difference(base, buffered);
                check(delta < 0.35, "Buffered extended shader differs from native by " + delta);
            }
        }
        System.out.println("Extended and base shaders match for default material layers");
    }

    private static GltfModel model(String name) {
        return GltfModelManager.getInstance().findModel(GltfRenderHarness.model(name).location());
    }

    private static void normalMapsPointUp(GltfRenderHarness harness) {
        RenderSystem.setShaderLights(new org.joml.Vector3f(0, 1, 0.05F).normalize(), new org.joml.Vector3f());
        try {
            for (boolean buffered : new boolean[]{false, true}) {
                for (float mirror : new float[]{1, -1}) {
                    float reference = -1;
                    for (boolean mirrored : new boolean[]{false, true}) {
                        for (boolean tangents : new boolean[]{false, true}) {
                            harness.begin(0, 0, 0);
                            Matrix4f pose = at(0, 0, -3).scale(mirror, 1, 1);
                            String name = "normal_" + mirrored + "_" + tangents + ".gltf";
                            if (mirror < 0) GL11.glFrontFace(GL11.GL_CW);
                            if (buffered) harness.drawBuffered(name, pose, DEFAULT); else harness.draw(name, pose);
                            GL11.glFrontFace(GL11.GL_CCW);
                            float lit = harness.pixel(0.5F, 0.5F)[0];
                            if (reference < 0) reference = lit;
                            check(lit > 0.65F, "Normal map faces away from the light above: " + name + " = " + lit);
                            check(Math.abs(lit - reference) < 0.02F, "Tangent sources disagree: " + name + " = " + lit + " vs " + reference);
                        }
                    }
                }
            }
        } finally {
            RenderSystem.setShaderLights(new org.joml.Vector3f(0.4F, 0.8F, 0.6F).normalize(), new org.joml.Vector3f(-0.6F, 0.4F, 0.5F).normalize());
        }
        System.out.println("Authored and derived tangents agree for mirrored UVs and negative scale, green up");
    }

    private static void negativeScaleKeepsFrontFaces(GltfRenderHarness harness) throws Exception {
        for (String scale : List.of("[1,1,1]", "[-1,1,1]", "[-1,-1,-1]", "[1,-2,0.5]")) {
            var fixture = new GltfFixture();
            fixture.sphere(fixture.material("{" + PAINT + "}"), 0.8F, 16).node("{\"mesh\":0,\"scale\":" + scale + "}")
                    .write(harness.pack, "scaled.gltf");
            harness.reload();
            for (boolean buffered : new boolean[]{false, true}) {
                harness.begin(0, 0, 1);
                if (buffered) harness.drawBuffered("scaled.gltf", at(0, 0, -4), DEFAULT); else harness.draw("scaled.gltf", at(0, 0, -4));
                GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
                float depth = depth();
                check(depth < expectedBackDepth(), "Negative scale " + scale + " drew inner faces, buffered=" + buffered + " depth=" + depth);
            }
        }
        System.out.println("Negative node scales keep outward faces in native and buffered rendering");
    }

    private static float expectedBackDepth() {
        return (200F + 0.05F) / (200F - 0.05F) * 0.5F + 0.5F - 200F * 0.05F / ((200F - 0.05F) * 4);
    }

    private static float depth() {
        try (var stack = org.lwjgl.system.MemoryStack.stackPush()) {
            var value = stack.mallocFloat(1);
            GL11.glReadPixels(128, 128, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, value);
            return value.get(0);
        }
    }

    private static void additionalUvSets(GltfRenderHarness harness) {
        for (boolean buffered : new boolean[]{false, true}) {
            harness.begin(0, 0, 0);
            if (buffered) harness.drawBuffered("uv3.glb", at(0, 0, -3), DEFAULT); else harness.draw("uv3.glb", at(0, 0, -3));
            float[] pixel = harness.pixel(0.5F, 0.5F);
            check(pixel[1] > 0.95F && pixel[0] < 0.05F, "TEXCOORD_3 was not sampled, buffered=" + buffered);
        }
        System.out.println("TEXCOORD_3 passed in native and buffered rendering");
    }

    private static double change(GltfRenderHarness harness, String first, String second) {
        harness.begin(0, 0, 0);
        harness.draw(first + ".gltf", at(0, 0, -3.5F));
        try (NativeImage a = harness.image()) {
            harness.begin(0, 0, 0);
            harness.draw(second + ".gltf", at(0, 0, -3.5F));
            try (NativeImage b = harness.image()) {
                return difference(a, b);
            }
        }
    }

    private static void layersChangeTheirOwnTerm(GltfRenderHarness harness) {
        check(change(harness, "paint", "paint_coated") > 0.8, "Clearcoat had no visible effect");
        check(change(harness, "cloth_plain", "cloth") > 0.8, "Sheen had no visible effect");
        check(change(harness, "paint", "matte") > 0.3, "Specular factor had no visible effect");
        check(change(harness, "paint", "dense") > 0.8, "Index of refraction had no visible effect");
        harness.begin(0, 0, 0);
        harness.draw("glow_quad.gltf", at(0, 0, -3), DEFAULT, GltfRenderMode.NATIVE);
        float strong = linear(harness.pixel(0.5F, 0.5F)[0]);
        harness.begin(0, 0, 0);
        harness.draw("glow_plain_quad.gltf", at(0, 0, -3), DEFAULT, GltfRenderMode.NATIVE);
        float plain = linear(harness.pixel(0.5F, 0.5F)[0]);
        check(Math.abs(strong - plain - 0.4F) < 0.02F, "Emissive strength is not linear: " + plain + " to " + strong);
        System.out.println("Clearcoat, sheen, specular, IOR and linear emissive strength passed");
    }

    private static float linear(float value) {
        return value <= 0.04045F ? value / 12.92F : (float) Math.pow((value + 0.055) / 1.055, 2.4);
    }

    private static void background(GltfRenderHarness harness) {
        harness.begin(0, 0, 0);
        harness.draw("background.gltf", at(0, 0, -6));
    }

    private static void transmission(GltfRenderHarness harness) {
        for (boolean batch : new boolean[]{false, true}) {
            background(harness);
            float[] behind = harness.pixel(0.5F, 0.6F);
            draw(harness, "glass_quad.gltf", at(0, 0, -3), batch);
            float[] through = harness.pixel(0.5F, 0.6F);
            for (int channel = 0; channel < 3; channel++) {
                check(Math.abs(through[channel] - behind[channel]) < 0.09F, "Clear thin glass changed the scene behind it: "
                        + behind[channel] + " to " + through[channel]);
            }
            check(depth() < 0.99F, "Transmissive surface did not write depth");
        }
        background(harness);
        draw(harness, "glass_rough_quad.gltf", at(0, 0, -3), false);
        float[] blurred = harness.pixel(0.49F, 0.6F);
        check(blurred[0] > 0.2F && blurred[1] > 0.2F && blurred[2] > 0.2F, "Rough glass did not blur across stripes");

        float[][] tints = new float[2][];
        for (int index = 0; index < 2; index++) {
            harness.begin(1, 1, 1);
            draw(harness, index == 0 ? "glass_thin_quad.gltf" : "glass_thick_quad.gltf", at(0, 0, -3), false);
            tints[index] = harness.pixel(0.5F, 0.5F);
        }
        check(tints[0][0] > tints[1][0] + 0.2F && tints[1][1] > tints[1][0] + 0.3F,
                "Thicker tinted glass did not absorb more red light");
        for (int index = 0; index < 2; index++) {
            harness.begin(1, 1, 1);
            draw(harness, "glass_thick_quad.gltf", at(0, 0, -3).scale(index == 0 ? 0.5F : 1), false);
            tints[index] = harness.pixel(0.5F, 0.5F);
        }
        check(tints[0][0] > tints[1][0] + 0.1F, "Thickness ignored the model scale");

        long before = GltfSceneColor.totalCaptures();
        background(harness);
        var requests = new java.util.ArrayList<GltfRenderRequest>();
        for (int index = 0; index < 64; index++) {
            requests.add(new GltfRenderRequest(GltfRenderHarness.model("glass.gltf"),
                    harness.context(at(index % 8 - 3.5F, index / 8 - 3.5F, -9).scale(0.4F), DEFAULT, GltfRenderMode.NATIVE)));
        }
        GltfApi.renderBatch(requests);
        check(GltfSceneColor.totalCaptures() == before + 1, "A glass batch copied the scene more than once");
        before = GltfSceneColor.totalCaptures();
        background(harness);
        draw(harness, "glass_low_index_quad.gltf", at(0, 0, -3), true);
        check(GltfSceneColor.totalCaptures() == before + 1, "Rough glass with a low index copied the scene twice");
        float[][] quality = new float[2][];
        for (int half = 0; half < 2; half++) {
            GltfClientConfig.TRANSMISSION_QUALITY.set(half == 0 ? GltfClientConfig.TransmissionQuality.FULL : GltfClientConfig.TransmissionQuality.HALF);
            GltfSceneColor.clear();
            background(harness);
            draw(harness, "glass_low_index_quad.gltf", at(0, 0, -3), false);
            quality[half] = harness.pixel(0.5F, 0.5F);
        }
        GltfClientConfig.TRANSMISSION_QUALITY.set(GltfClientConfig.TransmissionQuality.FULL);
        for (int channel = 0; channel < 3; channel++) check(Math.abs(quality[0][channel] - quality[1][channel]) < 0.12F,
                "Half quality blurs differently: " + java.util.Arrays.toString(quality[0]) + " and " + java.util.Arrays.toString(quality[1]));
        System.out.println("Transmission passed: depth, thin and rough glass, volume absorption, scale and one copy for 64 objects");
    }

    private static void draw(GltfRenderHarness harness, String name, Matrix4f pose, boolean batch) {
        if (!batch) harness.draw(name, pose);
        else GltfApi.renderBatch(List.of(new GltfRenderRequest(GltfRenderHarness.model(name),
                harness.context(pose, DEFAULT, GltfRenderMode.NATIVE))));
    }

    private static void variantsStayIndependent(GltfRenderHarness harness) {
        var coated = DEFAULT.withAppearance(GltfAppearance.DEFAULT.variant("Coated"));
        var glass = DEFAULT.withAppearance(GltfAppearance.DEFAULT.variant("Glass"));
        harness.begin(0.1F, 0.1F, 0.1F);
        harness.draw("variants.gltf", at(-1.2F, 0, -5));
        try (NativeImage alone = harness.image()) {
            harness.begin(0.1F, 0.1F, 0.1F);
            GltfApi.renderBatch(List.of(
                    new GltfRenderRequest(GltfRenderHarness.model("variants.gltf"), harness.context(at(1.2F, 0, -5), glass, GltfRenderMode.NATIVE)),
                    new GltfRenderRequest(GltfRenderHarness.model("variants.gltf"), harness.context(at(-1.2F, 0, -5), DEFAULT, GltfRenderMode.NATIVE)),
                    new GltfRenderRequest(GltfRenderHarness.model("variants.gltf"), harness.context(at(1.2F, 2, -5), coated, GltfRenderMode.NATIVE))));
            try (NativeImage mixed = harness.image()) {
                for (int y = 90; y < 166; y++) for (int x = 40; x < 100; x++) {
                    check(alone.getPixelRGBA(x, y) == mixed.getPixelRGBA(x, y), "Another instance's variant changed the default material");
                }
            }
        }
        var tint = DEFAULT.withAppearance(GltfAppearance.DEFAULT.variant("Glass").all(GltfMaterialOverride.NONE.tint(0.2F, 1, 0.2F, 1)));
        harness.begin(1, 1, 1);
        harness.draw("variants.gltf", at(0, 0, -4), tint, GltfRenderMode.NATIVE);
        float[] pixel = harness.pixel(0.5F, 0.5F);
        check(pixel[1] > pixel[0] + 0.2F, "Tint override dropped the transmission layer");
        System.out.println("Material variants, overrides and shared geometry passed with layered materials");
    }

    private static void guiAndFallback(GltfRenderHarness harness) {
        var captures = GltfSceneColor.totalCaptures();
        harness.begin(1, 0, 0);
        RenderSystem.setProjectionMatrix(new Matrix4f().ortho(-2, 2, -2, 2, -10, 10), VertexSorting.ORTHOGRAPHIC_Z);
        harness.drawBuffered("glass.gltf", at(0, 0, 0), DEFAULT);
        float[] pixel = harness.pixel(0.5F, 0.5F);
        check(pixel[0] > 0.7F, "GUI glass hid the background: " + pixel[0]);
        check(GltfSceneColor.totalCaptures() == captures, "GUI glass copied the scene");
        harness.begin(1, 1, 1);
        RenderSystem.setProjectionMatrix(new Matrix4f().ortho(-200, 200, -200, 200, -1000, 1000), VertexSorting.ORTHOGRAPHIC_Z);
        harness.drawBuffered("glass_thin.gltf", new Matrix4f().scale(100), DEFAULT);
        pixel = harness.pixel(0.5F, 0.5F);
        check(pixel[1] > 0.5F, "GUI scale darkened tinted glass: " + pixel[1]);
        GltfClientConfig.TRANSMISSION_QUALITY.set(GltfClientConfig.TransmissionQuality.BLENDED);
        try {
            background(harness);
            float[] behind = harness.pixel(0.5F, 0.6F);
            harness.draw("glass.gltf", at(0, 0, -3.5F));
            pixel = harness.pixel(0.5F, 0.6F);
            check(Math.abs(pixel[0] - behind[0]) < 0.2F && Math.abs(pixel[2] - behind[2]) < 0.2F, "Blended glass hid the background");
            check(GltfSceneColor.totalCaptures() == captures, "Blended glass copied the scene");
            GltfClientConfig.TRANSMISSION_QUALITY.set(GltfClientConfig.TransmissionQuality.HALF);
            background(harness);
            harness.draw("glass.gltf", at(0, 0, -3.5F));
            pixel = harness.pixel(0.5F, 0.6F);
            check(pixel[0] + pixel[1] + pixel[2] > 0.5F, "Half resolution glass is black");
        } finally {
            GltfClientConfig.TRANSMISSION_QUALITY.set(GltfClientConfig.TransmissionQuality.FULL);
        }
        System.out.println("GUI, blended and half-resolution transmission fallbacks passed");
    }

    private static void stateIsRestored(GltfRenderHarness harness) {
        background(harness);
        int marker = harness.canvas.getColorTextureId();
        int read = GL30.glGenFramebuffers();
        try {
            for (int unit = 12; unit < 22; unit++) {
                GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, unit % 2 == 0 ? 0 : 1);
            }
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GL11.glEnable(GL11.GL_SCISSOR_TEST);
            GL11.glScissor(0, 0, 256, 256);
            harness.draw("glass.gltf", at(0, 0, -3.5F));
            check(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST), "Scissor state leaked");
            check(GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING) == read, "Read framebuffer leaked");
            check(GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) == harness.canvas.frameBufferId, "Draw framebuffer leaked");
            check(GL11.glGetInteger(GL11.GL_FRONT_FACE) == GL11.GL_CCW, "Front face leaked");
            check(marker == harness.canvas.getColorTextureId(), "Canvas changed");
            for (int unit = 12; unit < 22; unit++) {
                GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
                check(GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D) == (unit % 2 == 0 ? 0 : 1), "Texture unit " + unit + " leaked");
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            }
        } finally {
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL30.glDeleteFramebuffers(read);
            harness.canvas.bindWrite(true);
        }
        harness.canvas.resize(128, 128, false);
        background(harness);
        harness.draw("glass.gltf", at(0, 0, -3.5F));
        harness.canvas.resize(256, 256, false);
        background(harness);
        harness.draw("glass.gltf", at(0, 0, -3.5F));
        check(GltfSceneColor.storageBytes() < (256 * 256 + 128 * 128) * 4 * 3 / 2, "Scene copy kept more than two sizes");
        int large = GltfSceneColor.texture();
        harness.canvas.resize(128, 128, false);
        background(harness);
        harness.draw("glass.gltf", at(0, 0, -3.5F));
        int small = GltfSceneColor.texture();
        harness.canvas.resize(256, 256, false);
        background(harness);
        harness.draw("glass.gltf", at(0, 0, -3.5F));
        check(small != large && GltfSceneColor.texture() == large, "Two views of different size recreated the scene copy");
        GltfSceneColor.trim(System.nanoTime() + 11_000_000_000L);
        check(GltfSceneColor.storageBytes() == 0, "Idle scene copies were kept");
        background(harness);
        harness.draw("glass.gltf", at(0, 0, -3.5F));
        harness.reload();
        check(GltfSceneColor.texture() == 0, "Resource reload kept the scene copy");
        System.out.println("Transmission restored framebuffer, scissor, texture units and front face, and released on resize and reload");
    }

    private static void gallery(GltfRenderHarness harness) throws Exception {
        background(harness);
        String[] names = {"paint", "paint_coated", "cloth", "matte", "dense", "glow", "glass", "glass_rough", "glass_thick"};
        for (int index = 0; index < names.length; index++) {
            harness.draw(names[index] + ".gltf", at((index % 3 - 1) * 1.05F, (1 - index / 3) * 1.05F, -4.3F).scale(0.48F));
        }
        harness.save("layers");
    }
}
