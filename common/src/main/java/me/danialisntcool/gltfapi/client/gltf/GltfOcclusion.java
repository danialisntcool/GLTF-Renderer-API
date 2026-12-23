package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.system.MemoryStack;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

// Tests bounds against a delayed copy of terrain depth. Missing or stale data means visible.
final class GltfOcclusion {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int BLOCK = 8;
    private static final int SLOTS = 3;
    private static final int MAX_AGE_FRAMES = 6;
    private static final long MAX_AGE_NANOS = 150_000_000L;
    private static final int MIN_CANDIDATES = 8;
    private static final int IDLE_FRAMES = 60;
    private static final int WORTH_MODELS = 4;
    private static final int WORTH_TRIANGLES = 4000;
    private static final int PROBE_INTERVAL = 20;

    private static final class Slot {
        int buffer;
        long fence;
        int width;
        int height;
        final Depth depth = new Depth();
    }

    static final class Depth {
        final Matrix4f viewProjection = new Matrix4f();
        float projectionScale;
        float projectionOffset;
        double x, y, z;
        long frame = Long.MIN_VALUE;
        long time;
        int width;
        int height;
        float[][] farthest = {};
        float[][] nearest = {};

        void build(int width, int height, java.nio.FloatBuffer values) {
            this.width = width;
            this.height = height;
            int levels = 33 - Integer.numberOfLeadingZeros(Math.max(width, height) - 1);
            if (farthest.length != levels || farthest[0].length != width * height) {
                farthest = new float[levels][];
                nearest = new float[levels][];
                for (int level = 0; level < levels; level++) {
                    int size = size(width, level) * size(height, level);
                    farthest[level] = new float[size];
                    nearest[level] = new float[size];
                }
            }
            for (int index = 0; index < width * height; index++) {
                farthest[0][index] = values.get(index * 2);
                nearest[0][index] = values.get(index * 2 + 1);
            }
            for (int level = 1; level < levels; level++) {
                int w = size(width, level), h = size(height, level), pw = size(width, level - 1), ph = size(height, level - 1);
                float[] far = farthest[level - 1], near = nearest[level - 1];
                for (int row = 0; row < h; row++) for (int column = 0; column < w; column++) {
                    int a = row * 2 * pw + column * 2;
                    int right = column * 2 + 1 < pw ? 1 : 0, up = row * 2 + 1 < ph ? pw : 0;
                    farthest[level][row * w + column] = Math.max(Math.max(far[a], far[a + right]), Math.max(far[a + up], far[a + up + right]));
                    nearest[level][row * w + column] = Math.min(Math.min(near[a], near[a + right]), Math.min(near[a + up], near[a + up + right]));
                }
            }
        }

        private static int size(int value, int level) {
            return Math.max(1, value + (1 << level) - 1 >> level);
        }

        private float distance(float depth) {
            float denominator = depth * 2 - 1 + projectionScale;
            return denominator < 0 ? projectionOffset / denominator : Float.POSITIVE_INFINITY;
        }

        private final float[] rectangle = new float[5];
        private final Vector4f corner = new Vector4f();
        private float far;
        private float near;

        // Fails when a corner leaves the captured view, because that area is unknown.
        private boolean project(AABB box, double inflate) {
            float left = 1, bottom = 1, right = -1, top = -1, depth = 1;
            for (int bits = 0; bits < 8; bits++) {
                viewProjection.transform(corner.set(
                        (float) (((bits & 1) == 0 ? box.minX - inflate : box.maxX + inflate) - x),
                        (float) (((bits & 2) == 0 ? box.minY - inflate : box.maxY + inflate) - y),
                        (float) (((bits & 4) == 0 ? box.minZ - inflate : box.maxZ + inflate) - z), 1));
                if (!(corner.w > 0.06F)) return false;
                float px = corner.x / corner.w, py = corner.y / corner.w;
                if (px < -1 || px > 1 || py < -1 || py > 1) return false;
                left = Math.min(left, px);
                right = Math.max(right, px);
                bottom = Math.min(bottom, py);
                top = Math.max(top, py);
                depth = Math.min(depth, corner.z / corner.w * 0.5F + 0.5F);
            }
            rectangle[0] = left;
            rectangle[1] = bottom;
            rectangle[2] = right;
            rectangle[3] = top;
            rectangle[4] = depth;
            return true;
        }

        private void sample() {
            int x0 = tile(rectangle[0], width, -1), x1 = tile(rectangle[2], width, 1);
            int y0 = tile(rectangle[1], height, -1), y1 = tile(rectangle[3], height, 1);
            int level = 0;
            while (level < farthest.length - 1 && ((x1 >> level) - (x0 >> level) > 3 || (y1 >> level) - (y0 >> level) > 3)) level++;
            int stride = size(width, level);
            far = 0;
            near = 1;
            for (int row = y0 >> level; row <= y1 >> level; row++) for (int column = x0 >> level; column <= x1 >> level; column++) {
                far = Math.max(far, farthest[level][row * stride + column]);
                near = Math.min(near, nearest[level][row * stride + column]);
            }
        }

        private static int tile(float ndc, int size, int margin) {
            return Math.max(0, Math.min(size - 1, (int) Math.floor((ndc * 0.5F + 0.5F) * size) + margin));
        }

        boolean occludes(AABB box, double cameraX, double cameraY, double cameraZ) {
            if (box.inflate(0.5).contains(cameraX, cameraY, cameraZ) || !project(box, 0.02)) return false;
            sample();
            if (far >= rectangle[4]) return false;
            double moved = Math.sqrt((cameraX - x) * (cameraX - x) + (cameraY - y) * (cameraY - y) + (cameraZ - z) * (cameraZ - z));
            if (moved < 1e-4) return true;
            // Moving the camera exposes more behind close occluders, so grow the box by that parallax.
            double farthestCorner = Math.sqrt(square(Math.max(Math.abs(box.minX - x), Math.abs(box.maxX - x)))
                    + square(Math.max(Math.abs(box.minY - y), Math.abs(box.maxY - y)))
                    + square(Math.max(Math.abs(box.minZ - z), Math.abs(box.maxZ - z))));
            float occluder = distance(near);
            double inflate = 0.02 + moved * (1 + farthestCorner / Math.max(0.05, occluder));
            if (inflate > 4 || !project(box, inflate)) return false;
            sample();
            return far < rectangle[4] && distance(near) >= occluder * 0.5F;
        }

        private static double square(double value) {
            return value * value;
        }
    }

    private static final Slot[] RING = new Slot[SLOTS];
    private static Depth current;
    private static int next;
    private static int program;
    private static int vertexArray;
    private static int framebuffer;
    private static int target;
    private static int targetWidth;
    private static int targetHeight;
    private static boolean unavailable;
    private static long frame;
    private static int candidates;
    private static int lastCandidates;
    private static int hidden;
    private static long hiddenTriangles;
    private static int quietFrames;

    private GltfOcclusion() {
    }

    static void beginFrame() {
        frame++;
        lastCandidates = candidates;
        quietFrames = hidden >= WORTH_MODELS || hiddenTriangles >= WORTH_TRIANGLES ? 0 : quietFrames + 1;
        candidates = hidden = 0;
        hiddenTriangles = 0;
        poll();
    }

    static boolean testing() {
        if (!GltfClientConfig.OCCLUSION_CULLING.get()) return false;
        candidates++;
        return fresh();
    }

    static boolean occluded(AABB box, Vec3 camera, int triangles) {
        if (!fresh() || !current.occludes(box, camera.x, camera.y, camera.z)) return false;
        hidden++;
        hiddenTriangles += triangles;
        GltfRenderMetrics.occluded();
        return true;
    }

    static boolean fresh() {
        return current != null && frame - current.frame <= MAX_AGE_FRAMES && System.nanoTime() - current.time <= MAX_AGE_NANOS;
    }

    private static boolean wanted() {
        if (unavailable || !GltfClientConfig.OCCLUSION_CULLING.get() || lastCandidates < MIN_CANDIDATES) return false;
        return quietFrames < IDLE_FRAMES || frame % PROBE_INTERVAL == 0;
    }

    // Called before entities, so moving objects never act as occluders.
    static void capture(Matrix4f view, Matrix4f projection, Vec3 camera) {
        if (!wanted() || GltfRenderer.isOrthographic(projection)) return;
        Slot slot = RING[next];
        if (slot == null) slot = RING[next] = new Slot();
        if (slot.fence != 0) return;
        try {
            int depth = depthTexture();
            if (depth == 0) return;
            render(slot, depth);
            var info = slot.depth;
            info.viewProjection.set(projection).mul(view);
            info.projectionScale = projection.m22();
            info.projectionOffset = projection.m32();
            info.x = camera.x;
            info.y = camera.y;
            info.z = camera.z;
            info.frame = frame;
            info.time = System.nanoTime();
            next = (next + 1) % SLOTS;
        } catch (IOException | RuntimeException | LinkageError failure) {
            clear();
            unavailable = true;
            LOGGER.warn("Occlusion culling is unavailable until the next resource reload", failure);
        }
    }

    private static int depthTexture() {
        int target = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        if (target == 0 || GL11.glGetInteger(GL13.GL_SAMPLES) > 0) return 0;
        int type = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT,
                GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
        return type != GL11.GL_TEXTURE ? 0 : GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER,
                GL30.GL_DEPTH_ATTACHMENT, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
    }

    private static void render(Slot slot, int depth) throws IOException {
        int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int pack = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        int alignment = GL11.glGetInteger(GL11.GL_PACK_ALIGNMENT), length = GL11.glGetInteger(GL11.GL_PACK_ROW_LENGTH);
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        try (GltfNativeState ignored = new GltfNativeState(1); MemoryStack stack = MemoryStack.stackPush()) {
            var viewport = stack.mallocInt(4);
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            var mask = stack.malloc(4);
            GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, mask);
            int width = (viewport.get(2) + BLOCK - 1) / BLOCK, height = (viewport.get(3) + BLOCK - 1) / BLOCK;
            try {
                if (program == 0) initialize();
                resize(width, height);
                if (scissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
                RenderSystem.disableDepthTest();
                RenderSystem.disableBlend();
                RenderSystem.disableCull();
                GL11.glColorMask(true, true, true, true);
                GlStateManager._activeTexture(GL13.GL_TEXTURE0);
                GlStateManager._bindTexture(depth);
                GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
                GL11.glViewport(0, 0, width, height);
                GlStateManager._glUseProgram(program);
                GL20.glUniform2i(GL20.glGetUniformLocation(program, "Origin"), viewport.get(0), viewport.get(1));
                GL20.glUniform2i(GL20.glGetUniformLocation(program, "Extent"), viewport.get(2), viewport.get(3));
                GlStateManager._glBindVertexArray(vertexArray);
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                if (slot.buffer == 0) slot.buffer = GL15.glGenBuffers();
                GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, slot.buffer);
                if (slot.width != width || slot.height != height) {
                    GL15.glBufferData(GL21.GL_PIXEL_PACK_BUFFER, (long) width * height * 8, GL15.GL_STREAM_READ);
                    slot.width = width;
                    slot.height = height;
                }
                GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
                GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
                GL11.glReadPixels(0, 0, width, height, GL30.GL_RG, GL11.GL_FLOAT, 0L);
                slot.fence = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            } finally {
                GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, alignment);
                GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, length);
                GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pack);
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
                GL11.glViewport(viewport.get(0), viewport.get(1), viewport.get(2), viewport.get(3));
                GL11.glColorMask(mask.get(0) != 0, mask.get(1) != 0, mask.get(2) != 0, mask.get(3) != 0);
                if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
            }
        }
    }

    private static void initialize() throws IOException {
        int vertex = compile(GL20.GL_VERTEX_SHADER, "gltf_depth_tiles.vsh");
        int fragment = 0;
        try {
            fragment = compile(GL20.GL_FRAGMENT_SHADER, "gltf_depth_tiles.fsh");
            program = GL20.glCreateProgram();
            GL20.glAttachShader(program, vertex);
            GL20.glAttachShader(program, fragment);
            GL20.glLinkProgram(program);
            if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0) throw new IOException(GL20.glGetProgramInfoLog(program));
            vertexArray = GlStateManager._glGenVertexArrays();
            framebuffer = GL30.glGenFramebuffers();
        } finally {
            GL20.glDeleteShader(vertex);
            if (fragment != 0) GL20.glDeleteShader(fragment);
        }
    }

    private static int compile(int type, String name) throws IOException {
        try (var input = GltfOcclusion.class.getResourceAsStream("/assets/gltf_renderer_api/shaders/core/" + name)) {
            if (input == null) throw new IOException("Missing " + name);
            int shader = GL20.glCreateShader(type);
            GL20.glShaderSource(shader, new String(input.readAllBytes(), StandardCharsets.UTF_8));
            GL20.glCompileShader(shader);
            if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == 0) {
                String log = GL20.glGetShaderInfoLog(shader);
                GL20.glDeleteShader(shader);
                throw new IOException(log);
            }
            return shader;
        }
    }

    private static void resize(int width, int height) throws IOException {
        if (target != 0 && targetWidth == width && targetHeight == height) return;
        int binding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int unpack = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        if (target == 0) target = GL11.glGenTextures();
        if (unpack != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, target);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RG32F, width, height, 0, GL30.GL_RG, GL11.GL_FLOAT, (java.nio.ByteBuffer) null);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, binding);
        if (unpack != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpack);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, target, 0);
        if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
            throw new IOException("Depth tile framebuffer is incomplete");
        }
        targetWidth = width;
        targetHeight = height;
    }

    private static void poll() {
        for (Slot slot : RING) {
            if (slot == null || slot.fence == 0) continue;
            int status = GL32.glClientWaitSync(slot.fence, 0, 0);
            if (status == GL32.GL_TIMEOUT_EXPIRED) continue;
            GL32.glDeleteSync(slot.fence);
            slot.fence = 0;
            if (status == GL32.GL_WAIT_FAILED || current != null && current.frame > slot.depth.frame) continue;
            int pack = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, slot.buffer);
            try {
                var data = GL30.glMapBufferRange(GL21.GL_PIXEL_PACK_BUFFER, 0, (long) slot.width * slot.height * 8, GL30.GL_MAP_READ_BIT);
                if (data == null) continue;
                slot.depth.build(slot.width, slot.height, data.asFloatBuffer());
                GL15.glUnmapBuffer(GL21.GL_PIXEL_PACK_BUFFER);
                current = slot.depth;
            } finally {
                GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pack);
            }
        }
    }

    static void clear() {
        for (int index = 0; index < SLOTS; index++) {
            Slot slot = RING[index];
            if (slot == null) continue;
            if (slot.fence != 0) GL32.glDeleteSync(slot.fence);
            if (slot.buffer != 0) GL15.glDeleteBuffers(slot.buffer);
            RING[index] = null;
        }
        if (program != 0) GL20.glDeleteProgram(program);
        if (vertexArray != 0) GlStateManager._glDeleteVertexArrays(vertexArray);
        if (framebuffer != 0) GL30.glDeleteFramebuffers(framebuffer);
        if (target != 0) GlStateManager._deleteTexture(target);
        program = vertexArray = framebuffer = target = targetWidth = targetHeight = next = 0;
        current = null;
        unavailable = false;
    }
}
