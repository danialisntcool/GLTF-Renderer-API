package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.api.client.GltfApi;
import me.danialisntcool.gltfapi.api.client.GltfBounds;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import java.nio.FloatBuffer;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

final class GltfScreenVisibilityTest {
    private static final Matrix4f PROJECTION = new Matrix4f().perspective((float) Math.toRadians(70), 1.5F, 0.05F, 300);

    @Test
    void boxTestNeverRejectsAContainedPointAndSeesFullContainment() {
        var random = new Random(3);
        int outside = 0, inside = 0;
        for (int round = 0; round < 20_000; round++) {
            Matrix4f clip = new Matrix4f(PROJECTION).rotateXYZ(random.nextFloat() * 6, random.nextFloat() * 6, random.nextFloat() * 6)
                    .translate(random.nextFloat() * 40 - 20, random.nextFloat() * 40 - 20, random.nextFloat() * 40 - 20)
                    .scale(random.nextBoolean() ? -1 : 1, 0.2F + random.nextFloat() * 3, 1);
            float[] box = {-1, -2, -0.5F, 1, 1, 3};
            var coverage = GltfNodeCuller.test(clip, box);
            boolean any = false, all = true;
            for (int sample = 0; sample < 30; sample++) {
                Vector4f point = clip.transform(new Vector4f(random.nextFloat() * 2 - 1, random.nextFloat() * 3 - 2, random.nextFloat() * 3.5F - 0.5F, 1));
                boolean visible = Math.abs(point.x) <= point.w && Math.abs(point.y) <= point.w && Math.abs(point.z) <= point.w;
                any |= visible;
                all &= visible;
            }
            if (coverage == GltfNodeCuller.Coverage.OUTSIDE) { assertFalse(any); outside++; }
            if (coverage == GltfNodeCuller.Coverage.INSIDE) { assertTrue(all); inside++; }
        }
        assertTrue(outside > 5000 && inside > 50, outside + " outside, " + inside + " inside");
    }

    @Test
    void depthPyramidKeepsExtremesForOddSizes() {
        var depth = new GltfOcclusion.Depth();
        int width = 13, height = 7;
        FloatBuffer values = FloatBuffer.allocate(width * height * 2);
        for (int index = 0; index < width * height; index++) values.put(index == 90 ? 0.9F : 0.5F).put(index == 12 ? 0.1F : 0.4F);
        depth.build(width, height, values.flip());
        int top = depth.farthest.length - 1;
        assertEquals(1, depth.farthest[top].length);
        assertEquals(0.9F, depth.farthest[top][0]);
        assertEquals(0.1F, depth.nearest[top][0]);
        assertEquals(7 * 4, depth.farthest[1].length);
    }

    @Test
    void occlusionIsConservativeAroundEdgesAndGaps() {
        var depth = new GltfOcclusion.Depth();
        depth.viewProjection.set(PROJECTION);
        depth.projectionScale = PROJECTION.m22();
        depth.projectionOffset = PROJECTION.m32();
        Vector4f wall = PROJECTION.transform(new Vector4f(0, 0, -5, 1));
        float value = wall.z / wall.w * 0.5F + 0.5F;
        for (boolean gap : new boolean[]{false, true}) {
            FloatBuffer values = FloatBuffer.allocate(48 * 32 * 2);
            for (int index = 0; index < 48 * 32; index++) {
                values.put(gap && index == 16 * 48 + 24 ? 1 : value).put(value);
            }
            depth.build(48, 32, values.flip());
            AABB behind = new AABB(-0.5, -0.5, -21, 0.5, 0.5, -20);
            assertEquals(!gap, depth.occludes(behind, 0, 0, 0));
            assertFalse(depth.occludes(new AABB(-0.5, -0.5, -5, 0.5, 0.5, -4), 0, 0, 0));
            assertFalse(depth.occludes(new AABB(-60, -0.5, -21, 0, 0.5, -20), 0, 0, 0));
            assertFalse(depth.occludes(new AABB(-1, -1, -1, 1, 1, 1), 0, 0, 0));
            assertFalse(depth.occludes(behind, 3, 0, 0));
        }
    }

    @Test
    void projectedSizeMatchesPerspectiveAndIgnoresRotation() {
        var bounds = new GltfBounds(new Vector3f(-1), new Vector3f(1));
        double radius = Math.sqrt(3), distance = 50;
        double expected = radius / Math.sqrt(distance * distance - radius * radius) * PROJECTION.m11() * 1080;
        double size = GltfFrame.projectedPixels(bounds, new Matrix4f().translation(0, 0, -50).rotateY(1), PROJECTION, 1080);
        assertEquals(expected, size, 0.01);
        assertEquals(size * 2, GltfFrame.projectedPixels(bounds, new Matrix4f().translation(0, 0, -50).scale(2), PROJECTION, 1080), size * 0.01);
        assertEquals(Double.POSITIVE_INFINITY, GltfFrame.projectedPixels(bounds, new Matrix4f(), PROJECTION, 1080));
    }

    @Test
    void impostorKeysRoundTripRotationsAndDirections() {
        var random = new Random(9);
        for (int index = 0; index < 2000; index++) {
            Quaternionf rotation = new Quaternionf().rotateXYZ(random.nextFloat() * 6, random.nextFloat() * 6, random.nextFloat() * 6).normalize();
            Quaternionf decoded = GltfImpostors.rotation(GltfImpostors.rotationIndex(rotation));
            assertTrue(Math.abs(rotation.dot(decoded)) > 0.97F, "rotation error " + rotation.dot(decoded));
            Vector3f direction = new Vector3f(random.nextFloat() - 0.5F, random.nextFloat() - 0.5F, random.nextFloat() - 0.5F).normalize();
            assertTrue(direction.dot(GltfImpostors.direction(GltfImpostors.directionIndex(direction.x, direction.y, direction.z))) > 0.97F);
            Matrix3f basis = GltfImpostors.basis(direction);
            assertEquals(1, basis.determinant(), 1e-4F);
            assertEquals(1, basis.transform(new Vector3f(direction)).z, 1e-4F);
        }
    }

    @Test
    void dissolveOptionValidatesAndSurvivesOtherEdits() {
        var options = GltfRenderOptions.DEFAULT.withDissolve(-0.25F).withScene("a").withAnimation("b", 1);
        assertEquals(-0.25F, options.dissolve());
        assertEquals(0, GltfRenderOptions.DEFAULT.dissolve());
        assertThrows(IllegalArgumentException.class, () -> GltfRenderOptions.DEFAULT.withDissolve(1));
        assertThrows(IllegalArgumentException.class, () -> GltfRenderOptions.DEFAULT.withDissolve(Float.NaN));
        assertTrue(GltfRenderer.drawsUndithered(GltfRenderOptions.DEFAULT.withDissolve(0.6F)));
        assertFalse(GltfRenderer.drawsUndithered(GltfRenderOptions.DEFAULT.withDissolve(-0.6F)));
        for (float share : new float[]{0.2F, 0.5F, 0.9F}) {
            assertNotEquals(GltfRenderer.drawsUndithered(GltfRenderOptions.DEFAULT.withDissolve(share)),
                    GltfRenderer.drawsUndithered(GltfRenderOptions.DEFAULT.withDissolve(-share)));
        }
        assertNotNull(GltfApi.model(ResourceLocation.fromNamespaceAndPath("a", "b")));
    }
}
