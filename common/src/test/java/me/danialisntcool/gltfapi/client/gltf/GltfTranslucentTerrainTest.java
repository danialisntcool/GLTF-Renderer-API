package me.danialisntcool.gltfapi.client.gltf;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class GltfTranslucentTerrainTest {
    private static final class Grid implements GltfTranslucentTerrain.Blocks {
        final Map<List<Integer>, Integer> kinds = new HashMap<>();
        final Set<List<Integer>> sections = new HashSet<>();
        int lookups;

        Grid set(int x, int y, int z, int kind) {
            kinds.put(List.of(x, y, z), kind);
            sections.add(List.of(x >> 4, y >> 4, z >> 4));
            return this;
        }

        @Override
        public boolean empty(int x, int y, int z) {
            lookups++;
            return !sections.contains(List.of(x, y, z));
        }

        @Override
        public int kind(int x, int y, int z) {
            lookups++;
            return kinds.getOrDefault(List.of(x, y, z), 0);
        }
    }

    @Test
    void findsGlassBetweenCameraAndModelInEveryDirection() {
        for (int[] axis : new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}}) {
            var grid = new Grid().set(axis[0] * 20, axis[1] * 20, axis[2] * 20, 7);
            assertTrue(GltfTranslucentTerrain.crosses(grid, 0.5, 0.5, 0.5, axis[0] * 30, axis[1] * 30, axis[2] * 30));
            assertFalse(GltfTranslucentTerrain.crosses(grid, 0.5, 0.5, 0.5, axis[0] * 15, axis[1] * 15, axis[2] * 15), "Glass behind the model does not hide it");
            assertFalse(GltfTranslucentTerrain.crosses(grid, 0.5, 0.5, 0.5, axis[0] * -30, axis[1] * -30, axis[2] * -30));
        }
    }

    @Test
    void sharedWaterHasNoFaceInside() {
        var sea = new Grid();
        for (int x = -8; x < 24; x++) for (int y = 0; y < 8; y++) sea.set(x, y, 0, 3);
        assertFalse(GltfTranslucentTerrain.crosses(sea, 0.5, 2.5, 0.5, 20, 3, 0), "Both ends are under water");
        assertTrue(GltfTranslucentTerrain.crosses(sea, 0.5, 9.5, 0.5, 10, -4, 0), "The surface lies between them");
        assertTrue(GltfTranslucentTerrain.crosses(sea, 0.5, 2.5, 0.5, 5, 10, 0), "Looking up out of the water crosses the surface");
        sea.set(5, 2, 0, 9);
        assertTrue(GltfTranslucentTerrain.crosses(sea, 0.5, 2.5, 0.5, 10, 0, 0), "Ice inside water has its own faces");
    }

    @Test
    void agreesWithDenseSampling() {
        var random = new Random(4);
        for (int round = 0; round < 400; round++) {
            var grid = new Grid();
            for (int index = 0; index < 60; index++) grid.set(random.nextInt(48) - 24, random.nextInt(48) - 24, random.nextInt(48) - 24, 1 + random.nextInt(2));
            double x = random.nextDouble() * 40 - 20, y = random.nextDouble() * 40 - 20, z = random.nextDouble() * 40 - 20;
            double dx = random.nextDouble() * 60 - 30, dy = random.nextDouble() * 60 - 30, dz = random.nextDouble() * 60 - 30;
            boolean expected = false;
            int first = grid.kind((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
            for (int sample = 1; sample <= 20000 && !expected; sample++) {
                double t = sample / 20000.0;
                expected = grid.kind((int) Math.floor(x + dx * t), (int) Math.floor(y + dy * t), (int) Math.floor(z + dz * t)) != first;
            }
            boolean actual = GltfTranslucentTerrain.crosses(grid, x, y, z, dx, dy, dz);
            if (expected) assertTrue(actual, "round " + round);
            else if (actual) assertTrue(grazes(grid, x, y, z, dx, dy, dz, first), "round " + round);
        }
    }

    // Dense sampling can step over a corner that the exact walk visits.
    private static boolean grazes(Grid grid, double x, double y, double z, double dx, double dy, double dz, int first) {
        for (int sample = 0; sample <= 4_000_000; sample++) {
            double t = sample / 4_000_000.0;
            if (grid.kind((int) Math.floor(x + dx * t), (int) Math.floor(y + dy * t), (int) Math.floor(z + dz * t)) != first) return true;
        }
        return false;
    }

    @Test
    void emptySectionsAreCrossedInOneStep() {
        var grid = new Grid();
        assertFalse(GltfTranslucentTerrain.crosses(grid, 0.5, 70.5, 0.5, 100, 3, 40));
        assertTrue(grid.lookups < 20, grid.lookups + " lookups");
    }
}
