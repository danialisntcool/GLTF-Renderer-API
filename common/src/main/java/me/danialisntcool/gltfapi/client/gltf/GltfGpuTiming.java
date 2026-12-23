package me.danialisntcool.gltfapi.client.gltf;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;

public final class GltfGpuTiming {
    private static final int CAPACITY = 512;
    private static final int[] START = new int[CAPACITY];
    private static final int[] END = new int[CAPACITY];
    private static final boolean[] PENDING = new boolean[CAPACITY];
    private static boolean enabled;
    private static boolean supported;
    private static long nanos;
    private static long samples;
    private static long dropped;
    private static int cursor;

    private GltfGpuTiming() {
    }

    private static int users;

    // The profiler and the live statistics can measure at the same time. Each compares two snapshots.
    public static void start() {
        users++;
        supported = GL.getCapabilities().OpenGL33 || GL.getCapabilities().GL_ARB_timer_query;
        enabled = supported;
    }

    public static boolean running() {
        return enabled;
    }

    static int begin() {
        if (!enabled) return -1;
        int slot = cursor;
        cursor = (cursor + 1) % CAPACITY;
        if (PENDING[slot]) {
            dropped++;
            return -1;
        }
        if (START[slot] == 0) {
            START[slot] = GL15.glGenQueries();
            END[slot] = GL15.glGenQueries();
        }
        GL33.glQueryCounter(START[slot], GL33.GL_TIMESTAMP);
        PENDING[slot] = true;
        return slot;
    }

    static void end(int slot) {
        if (slot >= 0) GL33.glQueryCounter(END[slot], GL33.GL_TIMESTAMP);
    }

    public static void poll() {
        if (!supported) return;
        for (int slot = 0; slot < CAPACITY; slot++) {
            if (PENDING[slot] && GL15.glGetQueryObjecti(END[slot], GL15.GL_QUERY_RESULT_AVAILABLE) != 0) {
                long duration = GL33.glGetQueryObjectui64(END[slot], GL15.GL_QUERY_RESULT)
                        - GL33.glGetQueryObjectui64(START[slot], GL15.GL_QUERY_RESULT);
                nanos += Math.max(0, duration);
                samples++;
                PENDING[slot] = false;
            }
        }
    }

    public static Snapshot snapshot() {
        int pending = 0;
        for (boolean value : PENDING) if (value) pending++;
        return new Snapshot(supported, nanos, samples, pending, dropped);
    }

    public static void stop() {
        if (users > 0) users--;
        if (users == 0) enabled = false;
        poll();
    }

    public static void clear() {
        users = 0;
        enabled = false;
        release();
        nanos = samples = dropped = 0;
        supported = false;
    }

    static void release() {
        for (boolean value : PENDING) if (value) dropped++;
        for (int slot = 0; slot < CAPACITY; slot++) {
            if (START[slot] != 0) GL15.glDeleteQueries(START[slot]);
            if (END[slot] != 0) GL15.glDeleteQueries(END[slot]);
            START[slot] = 0;
            END[slot] = 0;
            PENDING[slot] = false;
        }
        cursor = 0;
    }

    public record Snapshot(boolean supported, long nanos, long samples, int pending, long dropped) {
        public Snapshot minus(Snapshot before) {
            return new Snapshot(supported, nanos - before.nanos, samples - before.samples, pending, dropped - before.dropped);
        }

        // Draws without a free timer are assumed to cost as much as the measured ones.
        public double estimatedNanos() {
            return samples <= 0 ? 0 : (double) nanos / samples * (samples + dropped);
        }
    }
}
