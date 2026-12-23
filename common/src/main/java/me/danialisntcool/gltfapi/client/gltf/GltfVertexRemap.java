package me.danialisntcool.gltfapi.client.gltf;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import org.joml.Vector3f;

import java.util.BitSet;

final class GltfVertexRemap {
    private record Corner(int vertex, int x, int y, int z) {
    }

    private final int[] sources;
    private final int[] indices;
    private final float[] normals;
    private final int count;

    private GltfVertexRemap(int[] sources, int[] indices, float[] normals, int count) {
        this.sources = sources;
        this.indices = indices;
        this.normals = normals;
        this.count = count;
    }

    static GltfVertexRemap used(int[] indices, int vertexCount) {
        BitSet used = new BitSet(vertexCount);
        for (int index : indices) used.set(index);
        int count = used.cardinality();
        if (count == vertexCount) return new GltfVertexRemap(null, indices, null, count);
        int[] targets = new int[vertexCount];
        int[] sources = new int[count];
        int next = 0;
        for (int vertex = used.nextSetBit(0); vertex >= 0; vertex = used.nextSetBit(vertex + 1)) {
            targets[vertex] = next;
            sources[next++] = vertex;
        }
        int[] remapped = new int[indices.length];
        for (int index = 0; index < indices.length; index++) remapped[index] = targets[indices[index]];
        return new GltfVertexRemap(sources, remapped, null, count);
    }

    static GltfVertexRemap flat(float[] positions, int[] indices) {
        var known = new Object2IntOpenHashMap<Corner>(indices.length);
        known.defaultReturnValue(-1);
        var sources = new IntArrayList(indices.length);
        var normals = new it.unimi.dsi.fastutil.floats.FloatArrayList(indices.length * 3);
        int[] remapped = new int[indices.length];
        Vector3f edge = new Vector3f(), normal = new Vector3f();
        for (int triangle = 0; triangle + 2 < indices.length; triangle += 3) {
            int a = indices[triangle] * 3, b = indices[triangle + 1] * 3, c = indices[triangle + 2] * 3;
            normal.set(positions[b] - positions[a], positions[b + 1] - positions[a + 1], positions[b + 2] - positions[a + 2])
                    .cross(edge.set(positions[c] - positions[a], positions[c + 1] - positions[a + 1], positions[c + 2] - positions[a + 2]));
            float length = normal.length();
            if (length > 0 && Float.isFinite(length)) normal.div(length); else normal.set(0, 1, 0);
            // Neighbours in one plane share corners in spite of rounding.
            int x = Math.round(normal.x * 4096), y = Math.round(normal.y * 4096), z = Math.round(normal.z * 4096);
            for (int corner = triangle; corner < triangle + 3; corner++) {
                var key = new Corner(indices[corner], x, y, z);
                int vertex = known.getInt(key);
                if (vertex < 0) {
                    vertex = sources.size();
                    known.put(key, vertex);
                    sources.add(indices[corner]);
                    normals.add(normal.x);
                    normals.add(normal.y);
                    normals.add(normal.z);
                }
                remapped[corner] = vertex;
            }
        }
        return new GltfVertexRemap(sources.toIntArray(), remapped, normals.toFloatArray(), sources.size());
    }

    boolean changed() {
        return sources != null;
    }

    int count() {
        return count;
    }

    int[] indices() {
        return indices;
    }

    float[] normals() {
        return normals;
    }

    float[] apply(float[] values, int components) {
        if (sources == null) return values;
        float[] result = new float[count * components];
        for (int vertex = 0; vertex < count; vertex++) {
            System.arraycopy(values, sources[vertex] * components, result, vertex * components, components);
        }
        return result;
    }
}
