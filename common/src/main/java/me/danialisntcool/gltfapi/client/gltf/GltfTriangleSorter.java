package me.danialisntcool.gltfapi.client.gltf;

import org.joml.Matrix4f;

final class GltfTriangleSorter {
    private static final int BUCKETS = 256;
    private static final int[] FIRST = new int[BUCKETS + 1], SECOND = new int[BUCKETS + 1];
    private static float[] distances = new float[0];
    private static int[] keys = new int[0], swap = new int[0];

    private final int[] source;
    private final int[] triangles;
    private final int[] sorted;
    private final float[] centers;
    private final Matrix4f lastPose = new Matrix4f();
    private float[] lastPositions;
    private boolean valid;

    GltfTriangleSorter(int[] source) {
        this.source = source;
        triangles = new int[source.length / 3];
        sorted = new int[source.length];
        centers = new float[source.length];
    }

    int[] sort(Matrix4f pose, float[] positions) {
        int count = triangles.length;
        if (count <= 1) {
            return source;
        }
        boolean changed = positions != lastPositions;
        if (valid && !changed && lastPose.equals(pose)) {
            return sorted;
        }
        if (changed) readCenters(positions);
        if (distances.length < count) {
            int size = Math.max(count, distances.length * 2);
            distances = new float[size];
            keys = new int[size];
            swap = new int[size];
        }
        float nearest = Float.POSITIVE_INFINITY, farthest = 0;
        for (int triangle = 0, offset = 0; triangle < count; triangle++, offset += 3) {
            float cx = centers[offset], cy = centers[offset + 1], cz = centers[offset + 2];
            float x = pose.m00() * cx + pose.m10() * cy + pose.m20() * cz + pose.m30();
            float y = pose.m01() * cx + pose.m11() * cy + pose.m21() * cz + pose.m31();
            float z = pose.m02() * cx + pose.m12() * cy + pose.m22() * cz + pose.m32();
            float distance = x * x + y * y + z * z;
            distances[triangle] = distance;
            nearest = Math.min(nearest, distance);
            farthest = Math.max(farthest, distance);
        }
        lastPositions = positions;
        lastPose.set(pose);
        order(count, nearest, farthest);
        for (int triangle = 0, output = 0; triangle < count; triangle++, output += 3) {
            int offset = triangles[triangle] * 3;
            sorted[output] = source[offset];
            sorted[output + 1] = source[offset + 1];
            sorted[output + 2] = source[offset + 2];
        }
        valid = true;
        return sorted;
    }

    private void readCenters(float[] positions) {
        for (int offset = 0; offset < source.length; offset += 3) {
            int a = source[offset] * 3, b = source[offset + 1] * 3, c = source[offset + 2] * 3;
            for (int axis = 0; axis < 3; axis++) {
                centers[offset + axis] = (positions[a + axis] + positions[b + axis] + positions[c + axis]) * (1.0F / 3.0F);
            }
        }
    }

    // Two stable passes over 16-bit distances. Farther triangles get smaller keys and equal ones keep their file order.
    private void order(int count, float nearest, float farthest) {
        float scale = farthest > nearest ? 65535 / (farthest - nearest) : 0;
        java.util.Arrays.fill(FIRST, 0);
        java.util.Arrays.fill(SECOND, 0);
        for (int triangle = 0; triangle < count; triangle++) {
            int key = Math.min(65535, Math.max(0, (int) ((farthest - distances[triangle]) * scale)));
            keys[triangle] = key;
            FIRST[(key & 255) + 1]++;
            SECOND[(key >>> 8) + 1]++;
        }
        for (int bucket = 0; bucket < BUCKETS; bucket++) {
            FIRST[bucket + 1] += FIRST[bucket];
            SECOND[bucket + 1] += SECOND[bucket];
        }
        for (int triangle = 0; triangle < count; triangle++) swap[FIRST[keys[triangle] & 255]++] = triangle;
        for (int index = 0; index < count; index++) {
            int triangle = swap[index];
            triangles[SECOND[keys[triangle] >>> 8]++] = triangle;
        }
    }

    int[] order() {
        return triangles.length > 1 ? triangles : null;
    }
}
