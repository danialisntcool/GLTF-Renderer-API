package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.platform.Platform;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import me.danialisntcool.gltfapi.api.client.GltfApi;
import me.danialisntcool.gltfapi.api.client.GltfRenderMode;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import me.danialisntcool.gltfapi.client.render.GltfShaders;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import java.util.Random;

import static me.danialisntcool.gltfapi.client.gltf.GltfRenderHarness.check;
import static me.danialisntcool.gltfapi.client.gltf.GltfRenderHarness.difference;

public final class GltfVisibilitySmoke {
    private static final GltfRenderOptions DEFAULT = GltfRenderOptions.DEFAULT;
    private static final String LIT = "{\"pbrMetallicRoughness\":{\"baseColorFactor\":[%s,1],\"metallicFactor\":0,\"roughnessFactor\":0.8}}";

    private GltfVisibilitySmoke() {
    }

    public static void verify() throws Exception {
        try (var harness = new GltfRenderHarness(256)) {
            var cube = new GltfFixture();
            cube.box(cube.material(LIT.formatted("0.7,0.7,0.7"))).write(harness.pack, "cube.gltf");
            var ball = new GltfFixture();
            ball.sphere(ball.material(LIT.formatted("0.8,0.3,0.1")), 1, 16).write(harness.pack, "ball.gltf");
            parts().write(harness.pack, "parts.gltf");
        var lamp = new GltfFixture();
        lamp.sphere(lamp.material("{\"emissiveFactor\":[1,0.5,0]}"), 1, 8).write(harness.pack, "lamp.gltf");
            harness.reload();
            culledNodesNeverChangeTheImage(harness);
            dissolvePairsCoverEveryPixelOnce(harness);
            occlusionNeverHidesAVisibleBox(harness);
            occlusionRestoresStateAndExpires(harness);
            queueCullsAndImpostorsMatchGeometry(harness);
            harness.checkErrors("Visibility");
        }
    }

    private static GltfFixture parts() {
        var fixture = new GltfFixture();
        int material = fixture.material(LIT.formatted("0.2,0.6,0.9"));
        fixture.box(material);
        int offsets = fixture.accessor(5126, "VEC3", 0, 0, 0, 3, 0, 0, 0, 4, 0, -3, 2, 1);
        int times = fixture.accessor(5126, "SCALAR", 0, 1), moves = fixture.accessor(5126, "VEC3", 0, 0, 0, 0, 5, 0);
        fixture.node("{\"name\":\"root\",\"children\":[1,2,4],\"scale\":[-1,1,1]}")
                .node("{\"mesh\":0,\"translation\":[-6,0,0],\"rotation\":[0,0,0.3826834,0.9238795]}")
                .node("{\"name\":\"arm\",\"translation\":[5,0,0],\"children\":[3]}")
                .node("{\"mesh\":0,\"translation\":[2,-3,1],\"scale\":[1,-2,0.5]}")
                .node("{\"mesh\":0,\"translation\":[0,2,-3],\"scale\":[0.5,0.5,0.5],\"extensions\":{\"EXT_mesh_gpu_instancing\":{\"attributes\":{\"TRANSLATION\":"
                        + offsets + "}}}}");
        return fixture.extra("\"scenes\":[{\"nodes\":[0]}],\"animations\":[{\"name\":\"Lift\",\"samplers\":[{\"input\":" + times + ",\"output\":" + moves
                + "}],\"channels\":[{\"sampler\":0,\"target\":{\"node\":2,\"path\":\"translation\"}}]}]");
    }

    private static void culledNodesNeverChangeTheImage(GltfRenderHarness harness) {
        var random = new Random(7);
        var before = GltfRenderMetrics.visibilitySnapshot();
        for (int step = 0; step < 60; step++) {
            Matrix4f pose = new Matrix4f().rotateX(random.nextFloat() * 6).rotateY(random.nextFloat() * 6)
                    .translate(random.nextFloat() * 12 - 6, random.nextFloat() * 8 - 4, random.nextFloat() * 12 - 6);
            var options = step % 2 == 0 ? DEFAULT : DEFAULT.withAnimation("Lift", random.nextFloat());
            for (boolean buffered : new boolean[]{false, true}) {
                NativeImage[] images = new NativeImage[2];
                try {
                    for (int pass = 0; pass < 2; pass++) {
                        GltfClientConfig.NODE_CULLING.set(pass == 1);
                        harness.begin(0, 0, 0);
                        if (buffered) harness.drawBuffered("parts.gltf", pose, options);
                        else harness.draw("parts.gltf", pose, options, GltfRenderMode.NATIVE);
                        images[pass] = harness.image();
                    }
                    check(difference(images[0], images[1]) == 0, "Node culling changed the image at step " + step + ", buffered=" + buffered);
                } finally {
                    GltfClientConfig.NODE_CULLING.set(true);
                    for (NativeImage image : images) if (image != null) image.close();
                }
            }
        }
        long culled = GltfRenderMetrics.visibilitySnapshot().minus(before).nodesCulled();
        check(culled > 100, "Node culling never ran: " + culled);
        System.out.println("Node culling matched the unculled image in 120 views and skipped " + culled + " parts");
    }

    private static void dissolvePairsCoverEveryPixelOnce(GltfRenderHarness harness) {
        int worst = 0;
        Matrix4f pose = new Matrix4f().translation(0, 0, -4);
        harness.begin(0, 0, 0);
        harness.draw("ball.gltf", pose);
        try (NativeImage solid = harness.image()) {
            for (float share : new float[]{0.1F, 0.5F, 0.83F}) {
                int[] counts = new int[2];
                NativeImage[] halves = new NativeImage[2];
                for (int half = 0; half < 2; half++) {
                    harness.begin(0, 0, 0);
                    harness.draw("ball.gltf", pose, DEFAULT.withDissolve(half == 0 ? share : -share), half == 0 ? GltfRenderMode.NATIVE : GltfRenderMode.AUTO);
                    halves[half] = harness.image();
                }
                int covered = 0;
                for (int y = 0; y < 256; y++) for (int x = 0; x < 256; x++) {
                    int full = solid.getPixelRGBA(x, y) & 0xffffff, a = halves[0].getPixelRGBA(x, y) & 0xffffff, b = halves[1].getPixelRGBA(x, y) & 0xffffff;
                    if (full == 0) continue;
                    covered++;
                    if (a != 0) counts[0]++;
                    if (b != 0) counts[1]++;
                    check((a == 0) != (b == 0), "Dissolve pair overlaps or leaves a hole at " + x + "," + y);
                    int shown = a | b;
                    for (int shift = 0; shift < 24; shift += 8) {
                        worst = Math.max(worst, Math.abs((shown >> shift & 255) - (full >> shift & 255)));
                    }
                }
                check(Math.abs(counts[0] / (float) covered - share) < 0.03F, "Dissolve kept " + counts[0] + " of " + covered + " pixels for " + share);
                for (NativeImage image : halves) image.close();
            }
        }
        check(worst <= 1, "Dissolving changes colors by " + worst + "/255");
        System.out.println("Dissolve pairs covered every pixel exactly once, color difference " + worst + "/255");
    }

    private static Matrix4f view(float yaw, float pitch) {
        return new Matrix4f().rotateX(pitch).rotateY(yaw);
    }

    private static void wall(GltfRenderHarness harness, Matrix4f view, Vec3 camera, AABB wall) {
        Matrix4f pose = new Matrix4f(view).translate((float) (wall.getCenter().x - camera.x), (float) (wall.getCenter().y - camera.y),
                (float) (wall.getCenter().z - camera.z)).scale((float) wall.getXsize() / 2, (float) wall.getYsize() / 2, (float) wall.getZsize() / 2);
        harness.draw("cube.gltf", pose);
    }

    private static void occlusionNeverHidesAVisibleBox(GltfRenderHarness harness) {
        var random = new Random(11);
        int hidden = 0, tested = 0, moving = 0;
        int query = GL15.glGenQueries();
        try {
            for (int scene = 0; scene < 80; scene++) {
                Vec3 first = new Vec3(random.nextDouble() * 4 + 1000, 64, random.nextDouble() * 4 - 500);
                float yaw = random.nextFloat() * 6, pitch = random.nextFloat() - 0.5F;
                boolean moves = scene % 2 == 1;
                Vec3 second = moves ? first.add(random.nextDouble() * 0.3 - 0.15, random.nextDouble() * 0.1, random.nextDouble() * 0.3 - 0.15) : first;
                float yaw2 = yaw + (random.nextFloat() - 0.5F) * 0.2F;
                AABB[] walls = new AABB[6];
                for (int index = 0; index < walls.length; index++) {
                    double angle = yaw + (random.nextDouble() - 0.5) * 1.2, distance = 3 + random.nextDouble() * 14;
                    Vec3 center = first.add(Math.sin(angle) * distance, random.nextDouble() * 4 - 2, -Math.cos(angle) * distance);
                    double size = 1 + random.nextDouble() * 5;
                    walls[index] = AABB.ofSize(center, size, size, 0.5 + random.nextDouble() * size);
                }
                Matrix4f view = view(yaw, pitch);
                harness.begin(0, 0, 0);
                for (AABB wall : walls) if (!wall.contains(first)) wall(harness, view, first, wall);
                capture(harness, view, first);

                harness.begin(0, 0, 0);
                Matrix4f view2 = view(yaw2, pitch);
                for (AABB wall : walls) if (!wall.contains(second)) wall(harness, view2, second, wall);
                for (int index = 0; index < 60; index++) {
                    double angle = yaw + (random.nextDouble() - 0.5) * 1.4, distance = 2 + random.nextDouble() * 40;
                    Vec3 center = first.add(Math.sin(angle) * distance, random.nextDouble() * 8 - 4, -Math.cos(angle) * distance);
                    AABB box = AABB.ofSize(center, 0.3 + random.nextDouble(), 0.3 + random.nextDouble() * 2, 0.3 + random.nextDouble());
                    tested++;
                    if (!GltfOcclusion.occluded(box, second, 5000)) continue;
                    hidden++;
                    if (moves) moving++;
                    GL11.glColorMask(false, false, false, false);
                    RenderSystem.depthMask(false);
                    GL15.glBeginQuery(GL15.GL_SAMPLES_PASSED, query);
                    wall(harness, view2, second, box);
                    GL15.glEndQuery(GL15.GL_SAMPLES_PASSED);
                    RenderSystem.depthMask(true);
                    GL11.glColorMask(true, true, true, true);
                    int samples = GL15.glGetQueryObjecti(query, GL15.GL_QUERY_RESULT);
                    check(samples == 0, "Occlusion hid a box with " + samples + " visible samples in scene " + scene + ", moving=" + moves);
                }
            }
        } finally {
            GL15.glDeleteQueries(query);
        }
        check(hidden > 300 && moving > 40, "Occlusion test hid too few boxes to mean anything: " + hidden + ", moving " + moving);
        System.out.println("Occlusion hid " + hidden + " of " + tested + " boxes (" + moving + " after camera movement) with no visible sample");
    }

    private static void capture(GltfRenderHarness harness, Matrix4f view, Vec3 camera) {
        for (int index = 0; index < 7; index++) GltfWorldQueue.beginFrame();
        // A quiet scene is probed only now and then.
        for (int attempt = 0; attempt < 25 && !GltfOcclusion.fresh(); attempt++) {
            for (int index = 0; index < 8; index++) GltfOcclusion.testing();
            GltfWorldQueue.beginFrame();
            harness.canvas.bindWrite(true);
            GltfOcclusion.capture(view, harness.projection, camera);
            GL11.glFinish();
            GltfWorldQueue.beginFrame();
        }
    }

    private static void occlusionRestoresStateAndExpires(GltfRenderHarness harness) {
        Vec3 camera = new Vec3(0, 0, 0);
        AABB wall = AABB.ofSize(new Vec3(0, 0, -5), 30, 30, 1), box = AABB.ofSize(new Vec3(0, 0, -12), 1, 1, 1);
        harness.begin(0, 0, 0);
        wall(harness, new Matrix4f(), camera, wall);
        int pack = GL15.glGenBuffers();
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pack);
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glScissor(0, 0, 5, 5);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
        GL11.glColorMask(true, false, true, true);
        capture(harness, new Matrix4f(), camera);
        try (var stack = org.lwjgl.system.MemoryStack.stackPush()) {
            var mask = stack.malloc(4);
            GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, mask);
            check(mask.get(1) == 0 && GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING) == pack && GL11.glIsEnabled(GL11.GL_SCISSOR_TEST)
                    && GL11.glGetInteger(GL11.GL_PACK_ALIGNMENT) == 1
                    && GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) == harness.canvas.frameBufferId, "Depth capture leaked state");
        } finally {
            GL11.glColorMask(true, true, true, true);
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            GL15.glDeleteBuffers(pack);
        }
        check(GltfOcclusion.occluded(box, camera, 5000), "A box behind a full wall was not hidden");
        check(!GltfOcclusion.occluded(AABB.ofSize(new Vec3(0, 0, -5), 40, 1, 1), camera, 5000), "A box crossing the screen edge was hidden");
        check(!GltfOcclusion.occluded(AABB.ofSize(new Vec3(0, 0, -3), 1, 1, 1), camera, 5000), "A box in front of the wall was hidden");
        check(!GltfOcclusion.occluded(AABB.ofSize(new Vec3(0, 0, -2), 1, 1, 6), camera, 5000), "A box around the camera was hidden");
        check(!GltfOcclusion.occluded(box, camera.add(30, 0, 0), 5000), "A teleport reused old depth");
        for (int index = 0; index < 8; index++) GltfWorldQueue.beginFrame();
        check(!GltfOcclusion.occluded(box, camera, 5000), "Stale depth still hid a box");
        GltfClientConfig.OCCLUSION_CULLING.set(false);
        capture(harness, new Matrix4f(), camera);
        check(!GltfOcclusion.testing(), "Disabled occlusion culling still ran");
        GltfClientConfig.OCCLUSION_CULLING.set(true);
        System.out.println("Occlusion restored GL state and ignored stale, teleported, partial and disabled cases");
    }

    private static void queueCullsAndImpostorsMatchGeometry(GltfRenderHarness harness) throws Exception {
        Matrix4f view = view(0.3F, 0.2F);
        Platform.replaceInverseView(new Matrix3f(view).invert());
        Platform.levelLights(view, false);
        var shader = GltfShaders.modelShader();
        RenderSystem.setupShaderLights(shader);
        var light0 = new Vector3f(0, shader.LIGHT0_DIRECTION.getFloatBuffer());
        var light1 = new Vector3f(0, shader.LIGHT1_DIRECTION.getFloatBuffer());
        Vec3 camera = new Vec3(4000, 70, -300);
        try {
            NativeImage[] images = new NativeImage[3];
            var before = GltfRenderMetrics.visibilitySnapshot();
            for (int pass = 0; pass < 3; pass++) {
                GltfClientConfig.IMPOSTORS.set(pass > 0);
                harness.begin(0.2F, 0.2F, 0.2F);
                int drawn = crowd(harness, view, camera);
                check(drawn > 20 && drawn < 121, "World queue culled the wrong amount: " + drawn);
                images[pass] = harness.image();
                harness.save("crowd_" + pass);
                if (pass == 1) {
                    check(GltfRenderMetrics.visibilitySnapshot().minus(before).impostors() == 0, "An impostor was used before it was built");
                    check(difference(images[0], images[1]) == 0, "Missing impostors did not fall back to geometry");
                    for (int frame = 0; frame < 40; frame++) GltfWorldQueue.beginFrame();
                    RenderSystem.setupShaderLights(shader);
                    check(light0.equals(new Vector3f(0, shader.LIGHT0_DIRECTION.getFloatBuffer()))
                            && light1.equals(new Vector3f(0, shader.LIGHT1_DIRECTION.getFloatBuffer())),
                            "Building impostors changed the world's light directions");
                }
            }
            long used = GltfRenderMetrics.visibilitySnapshot().minus(before).impostors();
            check(used > 10, "Impostors were not used: " + used);
            double delta = difference(images[0], images[2]);
            check(delta < 1.1, "Impostors differ from geometry by " + delta);
            for (NativeImage image : images) image.close();
            harness.begin(0.2F, 0.2F, 0.2F);
            NativeImage empty = harness.image();
            before = GltfRenderMetrics.visibilitySnapshot();
            harness.light.getPixels().fillRect(0, 0, 16, 16, 0xffa0a0a0);
            harness.light.upload();
            GltfImpostors.clear();
            for (int frame = 0; frame < 2; frame++) {
                harness.begin(0.2F, 0.2F, 0.2F);
                crowd(harness, view, camera);
                if (frame == 0) for (int build = 0; build < 40; build++) GltfWorldQueue.beginFrame();
            }
            try (NativeImage dim = harness.image()) {
                GltfClientConfig.IMPOSTORS.set(false);
                harness.begin(0.2F, 0.2F, 0.2F);
                crowd(harness, view, camera);
                try (NativeImage geometry = harness.image()) {
                    double wrong = difference(geometry, dim), visible = difference(geometry, empty);
                    check(GltfRenderMetrics.visibilitySnapshot().minus(before).impostors() > 10, "The darkened crowd used no pictures");
                    check(wrong < visible * 0.12, "Pictures taken under a darkened light map are too dark: " + wrong + " of " + visible);
                }
            }
            empty.close();
            GltfClientConfig.IMPOSTORS.set(true);
            harness.light.getPixels().fillRect(0, 0, 16, 16, -1);
            harness.light.upload();
            before = GltfRenderMetrics.visibilitySnapshot();
            for (int frame = 0; frame < 6; frame++) {
                harness.begin(0, 0, 0);
                GltfWorldQueue.begin(view, camera);
                GltfApi.renderWorld(GltfRenderHarness.model("lamp.gltf"), harness.context(new Matrix4f(view).translate(0, 0, -90), DEFAULT, GltfRenderMode.NATIVE));
                var ball = harness.context(new Matrix4f(view).translate(3, 0, -90), DEFAULT, GltfRenderMode.NATIVE);
                GltfApi.renderWorld(GltfRenderHarness.model("ball.gltf"), new me.danialisntcool.gltfapi.api.client.GltfRenderContext(ball.poseStack(), harness.buffers,
                        0xf000f0, net.minecraft.client.renderer.texture.OverlayTexture.pack(0, true), DEFAULT).withRenderMode(GltfRenderMode.NATIVE));
                GltfWorldQueue.finish();
                GltfWorldQueue.reset();
            }
            check(GltfRenderMetrics.visibilitySnapshot().minus(before).impostors() == 0, "A glowing or hurt model became a picture");
            System.out.printf(java.util.Locale.ROOT, "World queue culled off-screen models; %d impostors differed from geometry by %.3f of 255%n", used, delta);
        } finally {
            GltfClientConfig.IMPOSTORS.set(false);
            Platform.replaceInverseView(new Matrix3f());
        }
    }

    private static int crowd(GltfRenderHarness harness, Matrix4f view, Vec3 camera) {
        GltfWorldQueue.begin(view, camera);
        int drawn = 0;
        for (int index = 0; index < 121; index++) {
            Matrix4f pose = new Matrix4f(view).translate((index % 11 - 5) * 4, -8, -(index / 11) * 5 - 12).rotateY(index).scale(0.8F);
            if (GltfApi.renderWorld(GltfRenderHarness.model("ball.gltf"), harness.context(pose, DEFAULT, GltfRenderMode.NATIVE))) drawn++;
        }
        GltfWorldQueue.finish();
        GltfWorldQueue.reset();
        return drawn;
    }
}
