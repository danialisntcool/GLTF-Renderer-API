package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.platform.Platform;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import me.danialisntcool.gltfapi.api.client.GltfReloadResult;
import me.danialisntcool.gltfapi.api.client.GltfAnimationController;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import me.danialisntcool.gltfapi.client.render.GltfShaders;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;

import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import static me.danialisntcool.gltfapi.client.gltf.GltfRenderHarness.check;

public final class GltfDeveloperSmoke {
    private static final GltfRenderOptions DEFAULT = GltfRenderOptions.DEFAULT;
    private static final Matrix4f POSE = new Matrix4f().translation(0, 0, -3);

    private GltfDeveloperSmoke() {
    }

    public static void verify() throws Exception {
        try (var harness = new GltfRenderHarness(256)) {
            textured(0x20C040FF).write(harness.pack, "a.gltf");
            textured(0x20C040FF).write(harness.pack, "b.gltf");
            textured(0xC02020FF).write(harness.pack, "other.gltf");
            channels().write(harness.pack, "channels.gltf");
            rig().write(harness.pack, "rig.gltf");
            harness.reload();
            reloadSwapsOneModelAndKeepsSharedTextures(harness);
            failedReloadKeepsTheOldModel(harness);
            obsoleteReloadsAreDiscarded(harness);
            repeatedReloadsDoNotLeak(harness);
            harness.reload();
            previewShowsChannelsAndRestoresState(harness);
            staleClips(harness);
            harness.checkErrors("Developer tools");
        }
    }

    private static GltfFixture animated(float duration) {
        var f = new GltfFixture();
        f.quad(f.material("{}"));
        int times = f.accessor(5126, "SCALAR", 0, duration);
        int values = f.accessor(5126, "VEC3", 0, 0, 0, 1, 0, 0);
        return f.extra("""
                "animations":[{"name":"Walk","samplers":[{"input":%d,"output":%d}],
                "channels":[{"sampler":0,"target":{"node":0,"path":"translation"}}]}]
                """.formatted(times, values));
    }

    private static void staleClips(GltfRenderHarness harness) throws Exception {
        String name = "live.gltf";
        animated(1).write(harness.pack, name);
        check(reload(harness, name).successful(), "Animated reload failed");
        var handle = GltfRenderHarness.model(name);
        var controller = GltfAnimationController.following(handle);
        var layer = controller.layer("base").state("walk", "Walk", GltfAnimationController.Playback.LOOP).play("walk");
        controller.advance(0.25);
        var replacement = new GltfFixture();
        replacement.quad(replacement.material("{}")).write(harness.pack, name);
        check(reload(harness, name).successful(), "Removing the clip failed");
        for (int i = 0; i < 4; ++i) {
            controller.advance(0.1);
            var options = GltfRenderOptions.DEFAULT.withPose(controller.pose());
            var model = GltfModelManager.getInstance().requireModel(id(name));
            check(model.renderState(options).transforms()[0].m30() == 0, "Missing animation did not use rest pose");
            harness.draw(name, new Matrix4f().translation(0, 0, -4), options,
                    me.danialisntcool.gltfapi.api.client.GltfRenderMode.NATIVE);
        }
        animated(2).write(harness.pack, name);
        check(reload(harness, name).successful(), "Restoring the clip failed");
        controller.advance(0.25);
        check(layer.timeSeconds() == 0.75, "Controller did not rescale playback to the new clip");
        System.out.println("Controller survived a removed and restored clip during hot reload");
    }

    private static GltfFixture textured(int rgba) {
        var fixture = new GltfFixture();
        int[] pixels = new int[512 * 512];
        Arrays.fill(pixels, rgba);
        for (int index = 0; index < pixels.length; index += 97) pixels[index] ^= 0x01010100;
        int texture = fixture.texture(512, 512, pixels);
        return fixture.quad(fixture.material("{\"pbrMetallicRoughness\":{\"baseColorTexture\":{\"index\":" + texture
                + "}},\"extensions\":{\"KHR_materials_unlit\":{}}}"));
    }

    private static GltfFixture channels() {
        var fixture = new GltfFixture();
        int packed = fixture.texture(1, 1, 0x4080C0FF);
        return fixture.quad(fixture.material("""
                {"pbrMetallicRoughness":{"baseColorFactor":[0.5,0.25,0.125,0.6],"metallicFactor":0.5,"roughnessFactor":0.5,
                "metallicRoughnessTexture":{"index":%1$d}},"occlusionTexture":{"index":%1$d},"emissiveFactor":[0,0.5,0],"alphaMode":"BLEND",
                "extensions":{"KHR_materials_clearcoat":{"clearcoatFactor":0.8,"clearcoatTexture":{"index":%1$d},"clearcoatRoughnessFactor":0.4},
                "KHR_materials_sheen":{"sheenColorFactor":[0,0,1],"sheenRoughnessFactor":0.7},
                "KHR_materials_specular":{"specularFactor":0.3,"specularColorFactor":[1,0.5,0]}}}""".formatted(packed)));
    }

    private static GltfFixture rig() {
        var fixture = new GltfFixture();
        fixture.box(fixture.material("{}"));
        return fixture.node("{\"name\":\"root\",\"children\":[1]}").node("{\"name\":\"arm\",\"mesh\":0,\"translation\":[0,1,0],\"children\":[2]}")
                .node("{\"name\":\"hand\",\"translation\":[0,2,0]}").extra("\"scenes\":[{\"nodes\":[0]}]");
    }

    private static ResourceLocation id(String name) {
        return GltfRenderHarness.model(name).location();
    }

    private static CompletableFuture<GltfReloadResult> start(GltfRenderHarness harness, String name, Executor workers) {
        var resources = new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(TestPlatform.pack("test", harness.pack)));
        return GltfModelManager.getInstance().reloadModel(id(name), resources, workers, Runnable::run);
    }

    private static GltfReloadResult reload(GltfRenderHarness harness, String name) {
        return start(harness, name, Runnable::run).join();
    }

    private static float[] draw(GltfRenderHarness harness, String name) {
        harness.begin(0, 0, 0);
        harness.draw(name, POSE);
        return harness.pixel(0.5F, 0.5F);
    }

    private static int glTexture(GltfRenderHarness harness, String name) {
        var model = GltfModelManager.getInstance().requireModel(id(name));
        return harness.textures.getTexture(model.textures().iterator().next()).getId();
    }

    private static void reloadSwapsOneModelAndKeepsSharedTextures(GltfRenderHarness harness) throws Exception {
        var manager = GltfModelManager.getInstance();
        var before = manager.textureStats();
        ResourceLocation shared = manager.requireModel(id("a.gltf")).textures().iterator().next();
        check(manager.requireModel(id("b.gltf")).usesTexture(shared), "Identical images were not shared");
        GltfModel other = manager.requireModel(id("b.gltf"));
        int version = manager.version();

        textured(0x2040E0FF).write(harness.pack, "a.gltf");
        check(reload(harness, "a.gltf").successful(), "Valid reload failed");
        check(manager.version() != version, "Reload did not change the version");
        check(draw(harness, "a.gltf")[2] > 0.8F, "Reload kept the old image");
        check(draw(harness, "b.gltf")[1] > 0.6F, "Reload damaged a shared image");
        check(manager.requireModel(id("b.gltf")) == other, "Reload replaced an unrelated model");
        check(manager.textureStats().uniqueTextures() == before.uniqueTextures() + 1, "Unexpected texture count " + manager.textureStats());

        ResourceLocation own = manager.requireModel(id("a.gltf")).textures().iterator().next();
        int texture = glTexture(harness, "a.gltf");
        check(reload(harness, "a.gltf").successful(), "Unchanged reload failed");
        check(glTexture(harness, "a.gltf") == texture, "An unchanged image was uploaded again");
        textured(0xE0E020FF).write(harness.pack, "a.gltf");
        check(reload(harness, "a.gltf").successful(), "Second image reload failed");
        check(manager.requireModel(id("a.gltf")).usesTexture(own), "A private texture changed its name");
        check(draw(harness, "a.gltf")[0] > 0.8F, "The second image is not shown");

        textured(0x20C040FF).write(harness.pack, "a.gltf");
        check(reload(harness, "a.gltf").successful(), "Reload to the original failed");
        check(manager.requireModel(id("a.gltf")).usesTexture(shared), "An identical image was not shared again");
        var after = manager.textureStats();
        check(after.residentBytes() == before.residentBytes() && after.uniqueTextures() == before.uniqueTextures()
                && after.modelReferences() == before.modelReferences(), "Texture accounting drifted: " + before + " to " + after);

        textured(0xFFFFFFFF).write(harness.pack, "added.gltf");
        check(reload(harness, "added.gltf").successful() && draw(harness, "added.gltf")[0] > 0.9F, "A new file could not be loaded");
        System.out.println("Hot reload swapped one model, kept shared textures and reused unchanged images");
    }

    private static void failedReloadKeepsTheOldModel(GltfRenderHarness harness) throws Exception {
        var manager = GltfModelManager.getInstance();
        GltfModel previous = manager.requireModel(id("other.gltf"));
        var file = harness.pack.resolve("assets/test/models/gltf/other.gltf");
        String valid = Files.readString(file);
        String[] broken = {"{", valid.replace("\"version\":\"2.0\"", "\"version\":\"1.0\""),
                valid.replaceFirst("data:image/png;base64,[^\"]+", "missing.png"), valid.replaceFirst("data:image/png;base64,[^\"]{40}", "data:image/png;base64,")};
        for (String content : broken) {
            Files.writeString(file, content);
            var result = reload(harness, "other.gltf");
            check(!result.successful() && !result.message().isBlank(), "Broken file reported success: " + result);
            check(manager.requireModel(id("other.gltf")) == previous, "A failed reload removed the old model");
            check(draw(harness, "other.gltf")[0] > 0.6F, "The old model no longer draws");
        }
        var half = new GltfFixture();
        int good = half.texture(1, 1, 0x123456FF);
        half.texture(1, 1, 0x654321FF);
        half.quad(half.material("{\"pbrMetallicRoughness\":{\"baseColorTexture\":{\"index\":" + good + "}},\"emissiveFactor\":[1,1,1],\"emissiveTexture\":{\"index\":1}}"));
        String damaged = half.json();
        int second = damaged.lastIndexOf("data:image/png;base64,") + 22;
        Files.writeString(file, damaged.substring(0, second) + "AAAA" + damaged.substring(second + 4));
        int textures = count(true);
        check(!reload(harness, "other.gltf").successful() && count(true) == textures, "A failed reload kept an uploaded image");
        Files.delete(file);
        check(!reload(harness, "other.gltf").successful() && manager.findModel(id("other.gltf")) == previous, "A deleted file removed the model");
        Files.writeString(file, valid);
        check(reload(harness, "other.gltf").successful(), "The repaired file did not load");

        Files.writeString(harness.pack.resolve("assets/test/models/gltf/never.gltf"), "{");
        check(!reload(harness, "never.gltf").successful() && manager.getFailure(id("never.gltf")).isPresent(), "A new broken file has no failure entry");
        textured(0x808080FF).write(harness.pack, "never.gltf");
        check(reload(harness, "never.gltf").successful() && manager.getFailure(id("never.gltf")).isEmpty(), "The failure entry stayed after a repair");
        System.out.println("Failed reloads kept the previous model and repairs recovered");
    }

    private static void obsoleteReloadsAreDiscarded(GltfRenderHarness harness) throws Exception {
        var manager = GltfModelManager.getInstance();
        ArrayDeque<Runnable> work = new ArrayDeque<>();
        textured(0xFF0000FF).write(harness.pack, "other.gltf");
        var old = start(harness, "other.gltf", work::add);
        check(manager.isReloading(id("other.gltf")), "The running reload is not reported");
        harness.reload();
        GltfModel current = manager.requireModel(id("other.gltf"));
        while (!work.isEmpty()) work.poll().run();
        check(!old.join().successful() && manager.requireModel(id("other.gltf")) == current, "An obsolete reload replaced newer data");

        textured(0x00FF00FF).write(harness.pack, "other.gltf");
        var staged = start(harness, "other.gltf", work::add);
        work.poll().run();
        check(!staged.isDone() && !work.isEmpty(), "The image should still be waiting");
        textured(0xFF0000FF).write(harness.pack, "other.gltf");
        harness.reload();
        current = manager.requireModel(id("other.gltf"));
        int images = count(true);
        while (!work.isEmpty()) work.poll().run();
        check(!staged.join().successful() && manager.requireModel(id("other.gltf")) == current && count(true) == images,
                "A half-finished reload replaced newer data or kept its image");

        var first = start(harness, "other.gltf", work::add);
        textured(0x0000FFFF).write(harness.pack, "other.gltf");
        var second = start(harness, "other.gltf", work::add);
        var third = start(harness, "other.gltf", work::add);
        while (!work.isEmpty()) work.poll().run();
        check(first.join().successful() && second.join() == third.join(), "Waiting requests were not merged");
        check(draw(harness, "other.gltf")[2] > 0.9F, "The newest file did not win");
        check(!manager.isReloading(id("other.gltf")), "A finished reload is still reported");
        System.out.println("Obsolete reloads were discarded and waiting requests merged");
    }

    private static void repeatedReloadsDoNotLeak(GltfRenderHarness harness) throws Exception {
        var manager = GltfModelManager.getInstance();
        reload(harness, "a.gltf");
        long resident = manager.textureStats().residentBytes();
        int textures = count(true), buffers = count(false);
        for (int round = 0; round < 40; round++) {
            textured(round % 2 == 0 ? 0x102030FF : 0x20C040FF).write(harness.pack, "a.gltf");
            check(reload(harness, "a.gltf").successful(), "Reload " + round + " failed");
            draw(harness, "a.gltf");
        }
        check(manager.textureStats().residentBytes() == resident, "Texture bytes grew over repeated reloads");
        check(count(true) <= textures + 1 && count(false) <= buffers + 2, "GL objects leaked: textures " + textures + " to " + count(true)
                + ", buffers " + buffers + " to " + count(false));
        System.out.println("40 reloads kept texture and buffer counts stable");
    }

    private static int count(boolean textures) {
        int count = 0;
        for (int name = 1; name < 4096; name++) if (textures ? GL11.glIsTexture(name) : GL15.glIsBuffer(name)) count++;
        return count;
    }

    private static void previewShowsChannelsAndRestoresState(GltfRenderHarness harness) throws Exception {
        ShaderInstance lines = new ShaderInstance(harness.resources, ResourceLocation.fromNamespaceAndPath("minecraft", "rendertype_lines"),
                com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR_NORMAL);
        GltfRenderHarness.set(GameRenderer.class, null, "rendertypeLinesShader", lines);
        GltfRenderHarness.set(GltfDebugDraw.class, null, "channelShader", GltfShaders.createChannel(harness.resources));
        var manager = GltfModelManager.getInstance();
        GltfModel model = manager.requireModel(id("channels.gltf"));
        var preview = new GltfPreview();
        preview.frame(model);
        preview.orbit(Math.toRadians(30), Math.toRadians(-18));
        float[][] expected = new float[GltfChannel.values().length][];
        expected[GltfChannel.BASE_COLOR.ordinal()] = new float[]{0.735F, 0.537F, 0.388F};
        expected[GltfChannel.ALPHA.ordinal()] = grey(0.6F);
        expected[GltfChannel.METALLIC.ordinal()] = grey(0.5F * 0xC0 / 255);
        expected[GltfChannel.ROUGHNESS.ordinal()] = grey(0.5F * 0x80 / 255);
        expected[GltfChannel.NORMAL.ordinal()] = new float[]{0.5F, 0.5F, 1};
        expected[GltfChannel.OCCLUSION.ordinal()] = grey(0x40 / 255F);
        expected[GltfChannel.EMISSIVE.ordinal()] = new float[]{0, 0.735F, 0};
        expected[GltfChannel.VERTEX_COLOR.ordinal()] = grey(1);
        expected[GltfChannel.CLEARCOAT.ordinal()] = grey(0.8F * 0x40 / 255);
        expected[GltfChannel.CLEARCOAT_ROUGHNESS.ordinal()] = grey(0.4F);
        expected[GltfChannel.TRANSMISSION.ordinal()] = grey(0);
        expected[GltfChannel.SHEEN_COLOR.ordinal()] = new float[]{0, 0, 1};
        expected[GltfChannel.SHEEN_ROUGHNESS.ordinal()] = grey(0.7F);
        expected[GltfChannel.SPECULAR.ordinal()] = grey(0.3F);
        expected[GltfChannel.SPECULAR_COLOR.ordinal()] = new float[]{1, 0.735F, 0};
        int compared = 0;
        for (GltfChannel channel : GltfChannel.values()) {
            float[] wanted = expected[channel.ordinal()];
            if (wanted == null) continue;
            harness.begin(0, 0, 0);
            preview.channel = channel;
            preview.draw(harness.buffers, 64, 32, 128, 128, model, DEFAULT);
            float[] actual = harness.pixel(0.5F, 96 / 256F);
            for (int index = 0; index < 3; index++) {
                check(Math.abs(actual[index] - wanted[index]) < 0.02F,
                        channel + " shows " + Arrays.toString(actual) + " instead of " + Arrays.toString(wanted));
            }
            compared++;
        }

        preview.channel = GltfChannel.FINAL;
        GltfModel rig = manager.requireModel(id("rig.gltf"));
        preview.frame(rig);
        preview.wireframe = preview.skeleton = preview.restBounds = preview.posedBounds = true;
        preview.selectedNode = 2;
        harness.begin(0, 0, 0);
        RenderSystem.setShaderFogStart(123);
        RenderSystem.enableBlend();
        RenderSystem.disableCull();
        String before = state();
        preview.draw(harness.buffers, 64, 32, 128, 128, rig, DEFAULT);
        check(before.equals(state()), "Preview changed state: " + before + " to " + state());
        RenderSystem.setShaderFogStart(1000);
        RenderSystem.disableBlend();
        RenderSystem.enableCull();
        harness.save("developer-preview");
        int inside = 0;
        try (NativeImage image = harness.image()) {
            for (int y = 0; y < 256; y++) for (int x = 0; x < 256; x++) {
                if ((image.getPixelRGBA(x, y) & 0xffffff) == 0) continue;
                inside++;
                check(x >= 64 && x < 192 && y >= 96 && y < 224, "Preview drew outside its area at " + x + "," + y);
            }
        }
        check(inside > 1000, "Preview drew only " + inside + " pixels");

        recordsOnlyWhileEnabled(harness, rig);
        GltfDebugDraw.clear();
        GltfRenderHarness.set(GameRenderer.class, null, "rendertypeLinesShader", null);
        lines.close();
        System.out.println("Preview matched " + compared + " material channels, stayed in its area and restored state");
    }

    private static void recordsOnlyWhileEnabled(GltfRenderHarness harness, GltfModel rig) throws Exception {
        Matrix4f pose = new Matrix4f().translation(0, -1, -8);
        harness.begin(0, 0, 0);
        harness.draw("rig.gltf", pose);
        check(((List<?>) GltfRenderHarness.get(GltfInspection.class, null, "RECORDED")).isEmpty(), "Draws were recorded while the overlay was off");
        GltfInspection.recording(true);
        try {
            harness.draw("rig.gltf", pose);
            String before = state();
            GltfInspection.drawWorld(true, true, false);
            check(before.equals(state()), "Overlay changed state: " + before + " to " + state());
            GltfInspection.beginFrame();
            check(GltfInspection.recorded() == 1, "Expected one recorded draw, found " + GltfInspection.recorded());
        } finally {
            GltfInspection.recording(false);
        }
        var memory = GltfInspection.memory(rig);
        check(memory.geometry() == rig.statistics().gpuBytes(), "Geometry estimate " + rig.statistics().gpuBytes() + " differs from uploads " + memory.geometry());
        check(GltfInspection.totals().textures() == GltfModelManager.getInstance().textureStats().residentBytes(), "Shared textures were counted twice");
    }

    private static float[] grey(float value) {
        return new float[]{value, value, value};
    }

    private static String state() {
        int[] viewport = new int[4], polygon = new int[2];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        GL11.glGetIntegerv(GL11.GL_POLYGON_MODE, polygon);
        StringBuilder text = new StringBuilder(Arrays.toString(viewport)).append(polygon[0]);
        for (int cap : new int[]{GL11.GL_BLEND, GL11.GL_CULL_FACE, GL11.GL_DEPTH_TEST, GL11.GL_SCISSOR_TEST, 0x2A02, GL11.GL_POLYGON_OFFSET_FILL}) {
            text.append(' ').append(GL11.glIsEnabled(cap));
        }
        return text.append(' ').append(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK)).append(GL11.glGetInteger(GL11.GL_DEPTH_FUNC))
                .append(' ').append(GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM)).append(RenderSystem.getProjectionMatrix().hashCode())
                .append(' ').append(RenderSystem.getModelViewMatrix().hashCode()).append(Platform.inverseView().hashCode())
                .append(' ').append(RenderSystem.getShaderFogStart()).append(' ').append(RenderSystem.getShaderLineWidth()).toString();
    }
}
