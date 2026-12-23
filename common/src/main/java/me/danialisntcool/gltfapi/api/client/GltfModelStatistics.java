package me.danialisntcool.gltfapi.api.client;

import org.joml.Vector3f;

public record GltfModelStatistics(
        int primitives,
        int vertices,
        int triangles,
        long gpuBytes,
        Vector3f minimum,
        Vector3f maximum
) {
    public GltfModelStatistics {
        minimum = new Vector3f(minimum);
        maximum = new Vector3f(maximum);
    }

    public double projectedDiameter(Vector3f scale, double distance, double focalLengthPixels) {
        if (!(distance > 0) || !(focalLengthPixels > 0)) return Double.POSITIVE_INFINITY;
        double x = (maximum.x - minimum.x) * scale.x;
        double y = (maximum.y - minimum.y) * scale.y;
        double z = (maximum.z - minimum.z) * scale.z;
        return Math.sqrt(x * x + y * y + z * z) * focalLengthPixels / distance;
    }

    @Override
    public Vector3f minimum() {
        return new Vector3f(minimum);
    }

    @Override
    public Vector3f maximum() {
        return new Vector3f(maximum);
    }
}
