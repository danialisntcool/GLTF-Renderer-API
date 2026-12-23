package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import me.danialisntcool.gltfapi.api.client.GltfApi;
import me.danialisntcool.gltfapi.api.client.GltfRenderMode;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import me.danialisntcool.gltfapi.api.client.GltfRenderRequest;
import me.danialisntcool.gltfapi.client.platform.DrawType;
import me.danialisntcool.gltfapi.client.platform.Vertices;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static me.danialisntcool.gltfapi.client.gltf.GltfRenderHarness.check;
import static me.danialisntcool.gltfapi.client.gltf.GltfRenderHarness.difference;
import static me.danialisntcool.gltfapi.client.gltf.GltfRenderHarness.model;

public final class GltfDrawPathSmoke {
    private static final int PARTS = 6, JOINTS = 12;

    public static void verify() throws Exception {
        try (var h = new GltfRenderHarness(256)) {
            crowd(h);
            for (int index = 0; index < 5; index++) {
                var ball = new GltfFixture();
                int texture = ball.texture(2, 2, 0xff | index * 50 << 24, -1);
                ball.sphere(ball.material("{\"pbrMetallicRoughness\":{\"roughnessFactor\":" + (0.2F + index * 0.15F) + ",\"metallicFactor\":" + index / 5F
                        + ",\"baseColorFactor\":[" + (1 - index / 6F) + ",0.5,0.7,1],\"baseColorTexture\":{\"index\":" + texture + "}}"
                        + (index % 2 == 0 ? "" : ",\"extensions\":{\"KHR_materials_clearcoat\":{\"clearcoatFactor\":" + index / 5F
                        + ",\"clearcoatTexture\":{\"index\":" + texture + "}}}") + "}"), 1, 10).write(h.pack, "ball" + index + ".gltf");
            }
            var parts = new GltfFixture();
            parts.sphere(parts.material("{\"name\":\"custom\"}"), 0.4F, 8);
            parts.sphere(parts.material("{\"pbrMetallicRoughness\":{\"metallicFactor\":0,\"baseColorFactor\":[0.2,0.9,0.4,1]}}"), 1, 12).write(h.pack, "parts.gltf");
            var bottle = new GltfFixture();
            bottle.sphere(bottle.material("{\"pbrMetallicRoughness\":{\"metallicFactor\":0,\"baseColorFactor\":[1,0,0,1]}}"), 0.6F, 12);
            bottle.sphere(bottle.material("{\"pbrMetallicRoughness\":{\"metallicFactor\":0,\"roughnessFactor\":0},\"extensions\":{\"KHR_materials_transmission\":{\"transmissionFactor\":1}}}"), 1, 12)
                    .write(h.pack, "bottle.gltf");
            var rotated = new GltfFixture();
            rotated.texture(2, 2, 0xff0000ff, 0x00ff00ff, 0x0000ffff, 0xffffffff);
            rotated.quad(rotated.material("{\"pbrMetallicRoughness\":{\"baseColorTexture\":{\"index\":0,\"extensions\":{\"KHR_texture_transform\":{\"rotation\":1.57079632679}}}},"
                    + "\"extensions\":{\"KHR_materials_unlit\":{}}}")).write(h.pack, "rotated.gltf");
            h.reload();
            texturesRotateAsInTheSpecification(h);
            batchMatchesSingles(h);
            customPartsKeepTheLightOfOtherParts(h);
            worldDrawsKeepTheColorOfTheCaller(h);
            bufferedGlassShowsWhatIsInside(h);
            customPartsAreDrawnBeforeGlass(h);
            sharedSkinsAreSentOnce(h);
            aMirrorKeepsTheQueueOfTheLevelAround(h);
            stateIsRestored(h);
            h.checkErrors("draw paths");
        }
        sorterAgreesWithAPlainSort();
        System.out.println("Batched, single and interleaved draws match, shared skins are sent once and texture state is restored");
    }

    private static List<GltfRenderRequest> scene(GltfRenderHarness h) {
        var requests = new ArrayList<GltfRenderRequest>();
        for (int index = 0; index < 24; index++) {
            var pose = new Matrix4f().translation((index % 6 - 2.5F) * 1.4F, (index / 6 - 1.5F) * 1.8F, -11).rotateY(index).scale(index % 5 == 4 ? -0.6F : 0.6F, 0.6F, 0.6F);
            var options = index % 2 == 0 ? GltfRenderOptions.DEFAULT.withAnimation("Move", index / 24F) : GltfRenderOptions.DEFAULT;
            if (index % 7 == 3) options = options.withDissolve(0.6F);
            requests.add(new GltfRenderRequest(model(index % 2 == 0 ? "crowd.gltf" : "ball" + index / 2 % 5 + ".gltf"), h.context(pose, options, GltfRenderMode.NATIVE)));
        }
        return requests;
    }

    private static void batchMatchesSingles(GltfRenderHarness h) {
        NativeImage[] images = new NativeImage[4];
        for (int path = 0; path < images.length; path++) {
            h.begin(0.2F, 0.2F, 0.2F);
            var requests = scene(h);
            if (path == 0) for (var request : requests) GltfApi.render(request.model(), request.context());
            if (path == 1) GltfApi.renderBatch(requests);
            if (path == 2) {
                GltfWorldQueue.begin(new Matrix4f(), net.minecraft.world.phys.Vec3.ZERO);
                for (var request : requests) GltfApi.renderWorld(request.model(), request.context());
                GltfWorldQueue.finish();
                GltfWorldQueue.endBlends();
            }
            if (path == 3) {
                // Other code uses the same texture units between two models.
                for (var request : requests) {
                    for (int unit = 0; unit < 12; unit++) {
                        GlStateManager._activeTexture(GL13.GL_TEXTURE0 + unit);
                        GlStateManager._bindTexture(unit % 2 == 0 ? 0 : h.canvas.getColorTextureId());
                    }
                    GlStateManager._glUseProgram(0);
                    GltfApi.render(request.model(), request.context());
                }
            }
            images[path] = h.image();
        }
        for (int path = 1; path < images.length; path++) {
            double delta = difference(images[0], images[path]);
            check(delta < 0.02, "Path " + path + " differs from single draws by " + delta);
        }
        check(images[0].getPixelRGBA(20, 20) != 0 && difference(images[0], images[0]) == 0, "Nothing to compare");
        for (NativeImage image : images) image.close();
    }

    // Turned counter-clockwise, the coordinates of the top left corner reach the blue texel at the bottom left.
    private static void texturesRotateAsInTheSpecification(GltfRenderHarness h) {
        for (boolean buffered : new boolean[]{false, true}) {
            h.begin(0, 0, 0);
            if (buffered) h.drawBuffered("rotated.gltf", new Matrix4f().translation(0, 0, -3), GltfRenderOptions.DEFAULT);
            else h.draw("rotated.gltf", new Matrix4f().translation(0, 0, -3));
            float[] corner = h.pixel(0.299F, 0.701F);
            check(corner[2] > 0.9F && corner[0] < 0.1F && corner[1] < 0.1F, "A rotated texture shows " + java.util.Arrays.toString(corner) + " instead of blue, buffered " + buffered);
        }
    }

    private static final Matrix4f FRONT = new Matrix4f().translation(0, 0, -4);

    private static void customPartsKeepTheLightOfOtherParts(GltfRenderHarness h) {
        h.begin(0, 0, 0);
        h.draw("parts.gltf", FRONT);
        float[] expected = h.pixel(0.62F, 0.5F);
        // Vanilla render types leave these units empty when a callback draws with them.
        me.danialisntcool.gltfapi.api.client.GltfMaterialRenderer renderer = context -> {
            for (int unit = 0; unit < 12; unit++) {
                RenderSystem.setShaderTexture(unit, 0);
                GlStateManager._activeTexture(GL13.GL_TEXTURE0 + unit);
                GlStateManager._bindTexture(0);
            }
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            return context.material().red() == 1;
        };
        me.danialisntcool.gltfapi.api.client.GltfMaterialRenderers.register(model("parts.gltf"), renderer);
        try {
            h.begin(0, 0, 0);
            h.draw("parts.gltf", FRONT);
            float[] actual = h.pixel(0.62F, 0.5F);
            for (int channel = 0; channel < 3; channel++) {
                check(Math.abs(expected[channel] - actual[channel]) < 0.01F, "A custom part changed the light of the next part: "
                        + java.util.Arrays.toString(actual) + " instead of " + java.util.Arrays.toString(expected));
            }
            check(expected[1] > 0.2F, "The test model is not visible");
        } finally {
            me.danialisntcool.gltfapi.api.client.GltfMaterialRenderers.unregister(model("parts.gltf"), renderer);
        }
    }

    private static void worldDrawsKeepTheColorOfTheCaller(GltfRenderHarness h) {
        for (String name : List.of("ball0.gltf", "bottle.gltf")) {
            NativeImage[] images = new NativeImage[2];
            for (int path = 0; path < 2; path++) {
                h.begin(0.2F, 0.2F, 0.2F);
                GltfWorldQueue.begin(new Matrix4f(), net.minecraft.world.phys.Vec3.ZERO);
                RenderSystem.setShaderColor(1, 0.3F, 0.3F, 1);
                var context = h.context(FRONT, GltfRenderOptions.DEFAULT, GltfRenderMode.NATIVE);
                if (path == 0) GltfApi.render(model(name), context);
                else GltfApi.renderWorld(model(name), context);
                RenderSystem.setShaderColor(1, 1, 1, 1);
                GltfWorldQueue.finish();
                GltfWorldQueue.endBlends();
                images[path] = h.image();
            }
            double delta = difference(images[0], images[1]);
            for (NativeImage image : images) image.close();
            check(delta < 0.02, "renderWorld lost the colour of the caller for " + name + ", difference " + delta);
        }
    }

    private static void aMirrorKeepsTheQueueOfTheLevelAround(GltfRenderHarness h) {
        NativeImage[] images = new NativeImage[2];
        for (int path = 0; path < 2; path++) {
            h.begin(0.2F, 0.2F, 0.2F);
            var context = h.context(FRONT, GltfRenderOptions.DEFAULT, GltfRenderMode.NATIVE);
            var second = h.context(new Matrix4f().translation(1.2F, 0.6F, -4), GltfRenderOptions.DEFAULT, GltfRenderMode.NATIVE);
            GltfWorldQueue.begin(new Matrix4f(), net.minecraft.world.phys.Vec3.ZERO);
            check(GltfApi.submit(model("ball0.gltf"), context) == me.danialisntcool.gltfapi.api.client.GltfDrawResult.QUEUED, "The level has no queue");
            if (path == 1) {
                GltfWorldQueue.begin(new Matrix4f().rotateY(1), new net.minecraft.world.phys.Vec3(50, 0, 0));
                GltfWorldQueue.finished(GltfWorldQueue.Stage.LEVEL);
            }
            check(GltfApi.submit(model("ball1.gltf"), second) == me.danialisntcool.gltfapi.api.client.GltfDrawResult.QUEUED, "The mirror ended the queue of the level around it");
            GltfWorldQueue.finish();
            GltfWorldQueue.endBlends();
            images[path] = h.image();
        }
        double delta = difference(images[0], images[1]);
        for (NativeImage image : images) image.close();
        check(delta < 0.02, "A mirror changed the picture by " + delta);
    }

    private static void bufferedGlassShowsWhatIsInside(GltfRenderHarness h) {
        h.begin(0, 0, 0);
        h.draw("bottle.gltf", FRONT);
        float[] direct = h.pixel(0.5F, 0.5F);
        h.begin(0, 0, 0);
        h.drawBuffered("bottle.gltf", FRONT, GltfRenderOptions.DEFAULT);
        float[] buffered = h.pixel(0.5F, 0.5F);
        check(direct[0] > 0.15F && Math.abs(direct[0] - buffered[0]) < 0.05F, "The part inside the glass is missing: "
                + java.util.Arrays.toString(buffered) + " instead of " + java.util.Arrays.toString(direct));
    }

    private static void customPartsAreDrawnBeforeGlass(GltfRenderHarness h) {
        var background = new float[1][];
        var type = new DrawType("gltf_custom_part_test", com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_TEX,
                com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS, 256, false, () -> {}, () -> {}) {
            @Override
            protected void submit(Runnable draw) {
                background[0] = h.pixel(0.5F, 0.5F);
            }
        };
        me.danialisntcool.gltfapi.api.client.GltfMaterialRenderer renderer = context -> {
            if (context.material().transmissive()) return false;
            var vertices = context.buffers().getBuffer(type);
            for (int corner = 0; corner < 4; corner++) Vertices.textured(vertices, corner % 2, corner / 2, 0, 0, 0);
            return true;
        };
        me.danialisntcool.gltfapi.api.client.GltfMaterialRenderers.register(model("bottle.gltf"), renderer);
        try {
            h.begin(0, 0, 1);
            h.draw("bottle.gltf", FRONT);
            check(background[0] != null && background[0][2] == 1 && background[0][0] == 0, "Glass was drawn before the custom part inside it");
        } finally {
            me.danialisntcool.gltfapi.api.client.GltfMaterialRenderers.unregister(model("bottle.gltf"), renderer);
        }
    }

    private static void sharedSkinsAreSentOnce(GltfRenderHarness h) {
        h.begin(0, 0, 0);
        var request = new GltfRenderRequest(model("crowd.gltf"), h.context(new Matrix4f().translation(0, 0, -5),
                GltfRenderOptions.DEFAULT.withAnimation("Move", 0.4F), GltfRenderMode.NATIVE));
        var before = GltfRenderMetrics.snapshot();
        GltfApi.renderBatch(List.of(request));
        var used = GltfRenderMetrics.snapshot().minus(before);
        check(used.draws() == PARTS, "Expected one draw per part, got " + used.draws());
        check(used.uploadedBytes() == PARTS * 128 + JOINTS * 64, "One entity sent " + used.uploadedBytes() + " bytes");
    }

    private static void stateIsRestored(GltfRenderHarness h) {
        h.begin(0, 0, 0);
        int[] names = new int[22];
        for (int unit = 0; unit < names.length; unit++) {
            names[unit] = GL11.glGenTextures();
            if (unit < 12) {
                GlStateManager._activeTexture(GL13.GL_TEXTURE0 + unit);
                GlStateManager._bindTexture(names[unit]);
            } else {
                GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, names[unit]);
            }
        }
        GL13.glActiveTexture(GlStateManager._getActiveTexture());
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE), program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM), array = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        GltfApi.renderBatch(scene(h));
        check(GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE) == active && GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) == program
                && GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING) == array, "Program, vertex array or active unit leaked");
        for (int unit = 0; unit < names.length; unit++) {
            if (unit == 10 || unit == 11) continue;
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
            check(GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D) == names[unit], "Texture unit " + unit + " leaked");
        }
        GL13.glActiveTexture(active);
        for (int unit = 0; unit < names.length; unit++) {
            if (unit < 12) {
                GlStateManager._activeTexture(GL13.GL_TEXTURE0 + unit);
                GlStateManager._deleteTexture(names[unit]);
            } else GL11.glDeleteTextures(names[unit]);
        }
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        RenderSystem.setShaderTexture(0, 0);
    }

    private static void sorterAgreesWithAPlainSort() {
        var random = new Random(11);
        for (int round = 0; round < 60; round++) {
            int count = 2 + random.nextInt(900);
            float[] positions = new float[count * 9];
            int[] indices = new int[count * 3];
            for (int index = 0; index < positions.length; index++) positions[index] = random.nextFloat() * 4 - 2;
            for (int index = 0; index < indices.length; index++) indices[index] = index;
            var pose = new Matrix4f().translation(random.nextFloat(), random.nextFloat(), -6).rotateXYZ(random.nextFloat(), random.nextFloat(), 0);
            int[] sorted = new GltfTriangleSorter(indices).sort(pose, positions);
            double range = 0, previous = Double.POSITIVE_INFINITY, first = 0;
            var seen = new java.util.BitSet();
            double worst = 0;
            for (int triangle = 0; triangle < count; triangle++) {
                int source = sorted[triangle * 3] / 3;
                check(sorted[triangle * 3 + 1] == source * 3 + 1 && sorted[triangle * 3 + 2] == source * 3 + 2 && !seen.get(source), "The sorter lost a triangle");
                seen.set(source);
                var center = new org.joml.Vector3f();
                for (int corner = 0; corner < 3; corner++) center.add(positions[source * 9 + corner * 3], positions[source * 9 + corner * 3 + 1], positions[source * 9 + corner * 3 + 2]);
                double distance = pose.transformPosition(center.div(3)).lengthSquared();
                if (triangle == 0) first = distance;
                worst = Math.max(worst, distance - previous);
                previous = Math.min(previous, distance);
                range = first - distance;
            }
            check(worst <= range / 30000 + 1e-3, "Triangles are out of order by " + worst + " of " + range);
        }
    }

    private static void crowd(GltfRenderHarness h) throws Exception {
        var f = new GltfFixture();
        int vertices = 60;
        for (int part = 0; part < PARTS; part++) {
            float[] position = new float[vertices * 3], normal = new float[vertices * 3], joint = new float[vertices * 4], weight = new float[vertices * 4], index = new float[vertices];
            for (int v = 0; v < vertices; v++) {
                double a = v * 0.7;
                position[v * 3] = (float) (Math.cos(a) * 0.5);
                position[v * 3 + 1] = -1 + part * 0.35F + (v % 3) * 0.1F;
                position[v * 3 + 2] = (float) (Math.sin(a) * 0.5);
                normal[v * 3] = (float) Math.cos(a);
                normal[v * 3 + 2] = (float) Math.sin(a);
                joint[v * 4] = part * 2 + v % 2;
                weight[v * 4] = 1;
                index[v] = v;
            }
            f.primitive("\"POSITION\":%d,\"NORMAL\":%d,\"JOINTS_0\":%d,\"WEIGHTS_0\":%d".formatted(f.accessor(5126, "VEC3", position),
                    f.accessor(5126, "VEC3", normal), f.accessor(5125, "VEC4", joint), f.accessor(5126, "VEC4", weight)), f.accessor(5125, "SCALAR", index),
                    f.material("{\"doubleSided\":true,\"pbrMetallicRoughness\":{\"metallicFactor\":0,\"baseColorFactor\":[" + part / 6F + ",0.8,0.3,1]}}"));
        }
        f.node("{\"mesh\":0,\"skin\":0}");
        StringBuilder list = new StringBuilder(), channels = new StringBuilder();
        int times = f.accessor(5126, "SCALAR", 0, 1), moves = f.accessor(5126, "VEC3", 0, 0, 0, 0.6F, 0.3F, 0);
        for (int joint = 1; joint <= JOINTS; joint++) {
            f.node("{}");
            list.append(joint == 1 ? "" : ",").append(joint);
            channels.append(joint == 1 ? "" : ",").append("{\"sampler\":0,\"target\":{\"node\":").append(joint).append(",\"path\":\"translation\"}}");
        }
        f.extra("\"skins\":[{\"joints\":[" + list + "]}],\"animations\":[{\"name\":\"Move\",\"samplers\":[{\"input\":" + times + ",\"output\":" + moves
                + "}],\"channels\":[" + channels + "]}]").write(h.pack, "crowd.gltf");
    }
}
