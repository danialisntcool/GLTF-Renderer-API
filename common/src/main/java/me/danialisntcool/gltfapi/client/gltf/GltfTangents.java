package me.danialisntcool.gltfapi.client.gltf;

import org.joml.Vector3f;

final class GltfTangents {
    private GltfTangents() {
    }

    // glTF images run downward in V, so the authored bitangent follows decreasing V.
    static float[] repaired(float[] tangents, float[] positions, float[] normals, float[] uvs, int[] indices) {
        float[] result = tangents.clone();
        float[] derived = null;
        Vector3f tangent = new Vector3f();
        Vector3f normal = new Vector3f();
        for (int vertex = 0; vertex < normals.length / 3; vertex++) {
            int offset = vertex * 4;
            normal.set(normals[vertex * 3], normals[vertex * 3 + 1], normals[vertex * 3 + 2]);
            tangent.set(tangents[offset], tangents[offset + 1], tangents[offset + 2]);
            float sign = tangents[offset + 3];
            if (Math.abs(Math.abs(sign) - 1) > 0.01F || !usable(tangent, normal)) {
                if (derived == null) derived = derive(positions, normals, uvs, indices);
                System.arraycopy(derived, offset, result, offset, 4);
                continue;
            }
            tangent.normalize();
            result[offset] = tangent.x;
            result[offset + 1] = tangent.y;
            result[offset + 2] = tangent.z;
            result[offset + 3] = sign < 0 ? -1 : 1;
        }
        return result;
    }

    private static boolean usable(Vector3f tangent, Vector3f normal) {
        float length = tangent.lengthSquared();
        if (!(length > 1e-8F) || !Float.isFinite(length)) return false;
        float along = tangent.dot(normal);
        return length * normal.lengthSquared() - along * along > 1e-6F * length;
    }

    static float[] derive(float[] positions, float[] normals, float[] uvs, int[] indices) {
        int vertices = normals.length / 3;
        float[] along = new float[vertices * 3];
        float[] across = new float[vertices * 3];
        for (int index = 0; index + 2 < indices.length; index += 3) {
            int a = indices[index], b = indices[index + 1], c = indices[index + 2];
            float u1 = uvs[b * 2] - uvs[a * 2], v1 = uvs[b * 2 + 1] - uvs[a * 2 + 1];
            float u2 = uvs[c * 2] - uvs[a * 2], v2 = uvs[c * 2 + 1] - uvs[a * 2 + 1];
            float determinant = u1 * v2 - u2 * v1;
            if (determinant == 0 || !Float.isFinite(1 / determinant)) continue;
            float sign = Math.signum(determinant);
            for (int axis = 0; axis < 3; axis++) {
                float e1 = positions[b * 3 + axis] - positions[a * 3 + axis];
                float e2 = positions[c * 3 + axis] - positions[a * 3 + axis];
                float t = (e1 * v2 - e2 * v1) * sign;
                float s = (e1 * u2 - e2 * u1) * sign;
                for (int corner = index; corner < index + 3; corner++) {
                    along[indices[corner] * 3 + axis] += t;
                    across[indices[corner] * 3 + axis] += s;
                }
            }
        }
        float[] result = new float[vertices * 4];
        Vector3f tangent = new Vector3f();
        Vector3f normal = new Vector3f();
        Vector3f bitangent = new Vector3f();
        for (int vertex = 0; vertex < vertices; vertex++) {
            int offset = vertex * 3;
            normal.set(normals[offset], normals[offset + 1], normals[offset + 2]);
            if (normal.lengthSquared() > 0) normal.normalize();
            tangent.set(along[offset], along[offset + 1], along[offset + 2]);
            tangent.fma(-tangent.dot(normal), normal);
            if (!(tangent.lengthSquared() > 1e-20F)) {
                if (Math.abs(normal.x) < 0.9F) tangent.set(1, 0, 0); else tangent.set(0, 1, 0);
                tangent.fma(-tangent.dot(normal), normal);
            }
            tangent.normalize();
            bitangent.set(across[offset], across[offset + 1], across[offset + 2]);
            int output = vertex * 4;
            result[output] = tangent.x;
            result[output + 1] = tangent.y;
            result[output + 2] = tangent.z;
            result[output + 3] = normal.cross(tangent, normal).dot(bitangent) < 0 ? -1 : 1;
        }
        return result;
    }
}
