package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.systems.RenderSystem;
import me.danialisntcool.gltfapi.api.client.GltfBounds;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryStack;

public final class GltfFrame {
    private static long index;
    private static double seconds;
    private static int viewportHeight;

    private GltfFrame() {
    }

    private static volatile boolean fades;

    public static void expectFades() {
        fades = true;
    }

    static boolean fades() {
        return fades;
    }

    static void begin() {
        index++;
        seconds = System.nanoTime() * 1e-9;
        viewportHeight = 0;
    }

    public static long index() {
        return index;
    }

    public static double seconds() {
        return seconds;
    }

    // Mirrors and portals draw with their own size inside one frame.
    static void viewportChanged() {
        viewportHeight = 0;
    }

    static int viewportHeight() {
        if (viewportHeight == 0) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                var values = stack.mallocInt(4);
                GL11.glGetIntegerv(GL11.GL_VIEWPORT, values);
                viewportHeight = Math.max(1, values.get(3));
            }
        }
        return viewportHeight;
    }

    // Infinite when the camera is inside the bounds.
    public static double projectedPixels(GltfBounds bounds, Matrix4f modelView) {
        return projectedPixels(bounds, modelView, RenderSystem.getProjectionMatrix(), viewportHeight());
    }

    static double projectedPixels(GltfBounds bounds, Matrix4f modelView, Matrix4f projection, int height) {
        Vector3f min = bounds.minimum(), max = bounds.maximum();
        Vector3f center = new Vector3f(min).add(max).mul(0.5F);
        float scale = (float) Math.sqrt(Math.max(modelView.getColumn(0, new Vector3f()).lengthSquared(),
                Math.max(modelView.getColumn(1, new Vector3f()).lengthSquared(), modelView.getColumn(2, new Vector3f()).lengthSquared())));
        double radius = max.distance(min) * 0.5 * scale;
        modelView.transformPosition(center);
        if (GltfRenderer.isOrthographic(projection)) return radius * Math.abs(projection.m11()) * height;
        double distance = center.length();
        return distance <= radius ? Double.POSITIVE_INFINITY
                : radius * projection.m11() * height / Math.sqrt(distance * distance - radius * radius);
    }
}
