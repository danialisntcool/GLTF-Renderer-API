package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.platform.Platform;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import me.danialisntcool.gltfapi.api.client.GltfAppearance;
import me.danialisntcool.gltfapi.api.client.GltfBounds;
import me.danialisntcool.gltfapi.api.client.GltfMaterialRenderers;
import me.danialisntcool.gltfapi.api.client.GltfNodeOverrides;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import me.danialisntcool.gltfapi.client.render.GltfShaders;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.system.MemoryStack;
import org.slf4j.Logger;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

final class GltfImpostors {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int TILE = 64;
    private static final int COLUMNS = 16;
    private static final int SIZE = TILE * COLUMNS;
    private static final int LEVELS = 3;
    private static final int BUILDS_PER_FRAME = 4;
    private static final int ROTATION_STEPS = 6;
    private static final int DIRECTION_STEPS = 8;
    private static final float CAMERA_DISTANCE = 40;
    private static final float MARGIN = 1.06F;

    private record Look(GltfModel model, String scene, GltfAppearance appearance, GltfNodeOverrides nodes) {
    }

    private static final class Subject {
        final GltfModel model;
        final GltfRenderOptions options;
        final Int2IntOpenHashMap tiles = new Int2IntOpenHashMap();

        Subject(GltfModel model, GltfRenderOptions options) {
            this.model = model;
            this.options = options;
            tiles.defaultReturnValue(-1);
        }
    }

    private record Wanted(Subject subject, int view) {
    }

    private static final int VIEWS = (DIRECTION_STEPS * 2 + 1) * (DIRECTION_STEPS * 2 + 1);
    private static final Map<Look, Subject> SUBJECTS = new HashMap<>();
    private static final Set<Wanted> WANTED = new LinkedHashSet<>();
    private static final Subject[] OWNERS = new Subject[COLUMNS * COLUMNS];
    private static final int[] OWNED = new int[COLUMNS * COLUMNS];
    private static final long[] USED = new long[COLUMNS * COLUMNS];
    private static final FloatArrayList INSTANCES = new FloatArrayList();
    private static final Quaternionf ROTATION = new Quaternionf();
    private static final Vector3f CENTER = new Vector3f();
    private static GltfModel lastModel;
    private static GltfRenderOptions lastOptions;
    private static Subject lastSubject;
    private static int vertexArray;
    private static int texture;
    private static int depth;
    private static int framebuffer;
    private static boolean unavailable;
    private static final int MAX_SUBJECTS = 512;
    private static boolean full;
    private static Object lighting;

    private GltfImpostors() {
    }

    static boolean enabled() {
        return GltfClientConfig.IMPOSTORS.get() && !unavailable && !GltfShaderPackCompat.isShaderPackInUse()
                && GltfShaders.impostorShader() != null;
    }

    private static Subject subject(GltfModel model, GltfRenderOptions options) {
        if (model == lastModel && options == lastOptions) return lastSubject;
        lastModel = model;
        lastOptions = options;
        boolean eligible = !options.animated() && options.nodeRotationOffsets().isEmpty() && options.dissolve() == 0
                && !model.hasDeformation() && !model.requiresCpuDeformation()
                && !model.hasBlendedPrimitives(options) && !model.hasTransmission(options) && !model.glows(options)
                && !options.appearance().usesExternalTextures()
                && GltfMaterialRenderers.find(model.location()) == null;
        Look look = eligible ? new Look(model, options.scene(), options.appearance(), options.nodes()) : null;
        lastSubject = look == null ? null : SUBJECTS.get(look);
        if (look != null && lastSubject == null) {
            // Pictures already queued for this frame need their tiles, so a full table is emptied between frames.
            if (SUBJECTS.size() >= MAX_SUBJECTS) full = true;
            else SUBJECTS.put(look, lastSubject = new Subject(model, options));
        }
        return lastSubject;
    }

    static boolean submit(GltfModel model, GltfRenderOptions options, GltfRenderState state, Matrix4f modelView,
                          Matrix4f relative, int light, int overlay) {
        if (overlay != OverlayTexture.NO_OVERLAY) return false;
        float[] box = state.box(model);
        float dx = box[3] - box[0], dy = box[4] - box[1], dz = box[5] - box[2];
        float sx = lengthSquared(relative.m00(), relative.m01(), relative.m02());
        float radius = (float) Math.sqrt((dx * dx + dy * dy + dz * dz) * sx) * 0.5F;
        relative.transformPosition(CENTER.set(box[0] + dx * 0.5F, box[1] + dy * 0.5F, box[2] + dz * 0.5F));
        float distance = CENTER.length();
        if (!(distance > radius * 4) || radius * RenderSystem.getProjectionMatrix().m11() * GltfFrame.viewportHeight()
                >= GltfClientConfig.IMPOSTOR_PIXELS.get() * distance) return false;
        if (Math.abs(lengthSquared(relative.m10(), relative.m11(), relative.m12()) - sx) > sx * 0.04F
                || Math.abs(lengthSquared(relative.m20(), relative.m21(), relative.m22()) - sx) > sx * 0.04F
                || relative.determinant3x3() <= 0) return false;
        Subject subject = subject(model, options);
        if (subject == null) return false;
        int view = rotationIndex(relative.getNormalizedRotation(ROTATION)) * VIEWS
                + directionIndex(-CENTER.x / distance, -CENTER.y / distance, -CENTER.z / distance);
        int tile = subject.tiles.get(view);
        if (tile < 0) {
            if (WANTED.size() < 256) WANTED.add(new Wanted(subject, view));
            return false;
        }
        USED[tile] = GltfFrame.index();
        INSTANCES.add(CENTER.x);
        INSTANCES.add(CENTER.y);
        INSTANCES.add(CENTER.z);
        INSTANCES.add(radius * MARGIN);
        INSTANCES.add(tile);
        INSTANCES.add(light & 65535);
        INSTANCES.add(light >>> 16 & 65535);
        INSTANCES.add(0);
        GltfRenderMetrics.impostor();
        return true;
    }

    private static float lengthSquared(float x, float y, float z) {
        return x * x + y * y + z * z;
    }

    static int rotationIndex(Quaternionf rotation) {
        float sign = (rotation.w < 0 || rotation.w == 0 && rotation.y < 0 ? -1 : 1) * ROTATION_STEPS;
        int base = ROTATION_STEPS * 2 + 1;
        return (((Math.round(rotation.x * sign) + ROTATION_STEPS) * base + Math.round(rotation.y * sign) + ROTATION_STEPS) * base
                + Math.round(rotation.z * sign) + ROTATION_STEPS) * base + Math.round(rotation.w * sign) + ROTATION_STEPS;
    }

    static Quaternionf rotation(int index) {
        float[] values = new float[4];
        for (int component = 3; component >= 0; component--) {
            values[component] = index % (ROTATION_STEPS * 2 + 1) - ROTATION_STEPS;
            index /= ROTATION_STEPS * 2 + 1;
        }
        return new Quaternionf(values[0], values[1], values[2], values[3]).normalize();
    }

    static int directionIndex(float dx, float dy, float dz) {
        float sum = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
        float x = dx / sum, z = dz / sum;
        if (dy < 0) {
            float folded = (1 - Math.abs(z)) * (x < 0 ? -1 : 1);
            z = (1 - Math.abs(x)) * (z < 0 ? -1 : 1);
            x = folded;
        }
        int column = Math.round((x + 1) * DIRECTION_STEPS), row = Math.round((z + 1) * DIRECTION_STEPS);
        return row * (DIRECTION_STEPS * 2 + 1) + column;
    }

    static Vector3f direction(int index) {
        float x = index % (DIRECTION_STEPS * 2 + 1) / (float) DIRECTION_STEPS - 1;
        float z = index / (DIRECTION_STEPS * 2 + 1) / (float) DIRECTION_STEPS - 1;
        float y = 1 - Math.abs(x) - Math.abs(z);
        if (y < 0) {
            float folded = (1 - Math.abs(z)) * (x < 0 ? -1 : 1);
            z = (1 - Math.abs(x)) * (z < 0 ? -1 : 1);
            x = folded;
        }
        return new Vector3f(x, y, z).normalize();
    }

    // Rows are right, up and toward the viewer.
    static Matrix3f basis(Vector3f towardViewer) {
        Vector3f reference = Math.abs(towardViewer.y) > 0.99F ? new Vector3f(0, 0, -1) : new Vector3f(0, 1, 0);
        Vector3f right = reference.cross(towardViewer, new Vector3f()).normalize();
        Vector3f up = new Vector3f(towardViewer).cross(right);
        return new Matrix3f(right.x, up.x, towardViewer.x, right.y, up.y, towardViewer.y, right.z, up.z, towardViewer.z);
    }

    // Runs before level rendering, so shader-pack state cannot affect the pictures.
    static void beginFrame() {
        INSTANCES.clear();
        var level = Minecraft.getInstance().level;
        Object current = level == null ? null : level.effects();
        if (full || current != lighting) clearTiles();
        lighting = current;
        full = false;
        if (WANTED.isEmpty()) return;
        if (!enabled()) {
            WANTED.clear();
            return;
        }
        try {
            build();
        } catch (RuntimeException | LinkageError failure) {
            clear();
            unavailable = true;
            LOGGER.warn("Impostors are unavailable until the next resource reload", failure);
        }
    }

    private static void build() {
        int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING), read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        Matrix4f projection = new Matrix4f(RenderSystem.getProjectionMatrix());
        var sorting = RenderSystem.getVertexSorting();
        var shader = GltfShaders.modelShader();
        RenderSystem.setupShaderLights(shader);
        Vector3f light0 = new Vector3f(0, shader.LIGHT0_DIRECTION.getFloatBuffer());
        Vector3f light1 = new Vector3f(0, shader.LIGHT1_DIRECTION.getFloatBuffer());
        Matrix3f inverseView = Platform.replaceInverseView(new Matrix3f());
        float fogStart = RenderSystem.getShaderFogStart(), fogEnd = RenderSystem.getShaderFogEnd();
        float[] color = RenderSystem.getShaderColor().clone();
        try (GltfNativeState ignored = new GltfNativeState(); MemoryStack stack = MemoryStack.stackPush()) {
            var viewport = stack.mallocInt(4);
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            var clear = stack.mallocFloat(4);
            GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, clear);
            try {
                allocate();
                GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
                RenderSystem.setShaderFogStart(Float.MAX_VALUE / 4);
                RenderSystem.setShaderFogEnd(Float.MAX_VALUE / 2);
                RenderSystem.setShaderColor(1, 1, 1, 1);
                GL11.glEnable(GL11.GL_SCISSOR_TEST);
                RenderSystem.depthFunc(GL11.GL_LEQUAL);
                var iterator = WANTED.iterator();
                for (int count = 0; count < BUILDS_PER_FRAME && iterator.hasNext(); count++) {
                    Wanted wanted = iterator.next();
                    iterator.remove();
                    if (GltfModelManager.getInstance().findModel(wanted.subject.model.location()) == wanted.subject.model) render(wanted);
                }
                GL11.glDisable(GL11.GL_SCISSOR_TEST);
                GlStateManager._bindTexture(texture);
                GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
            } finally {
                if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST); else GL11.glDisable(GL11.GL_SCISSOR_TEST);
                GL11.glClearColor(clear.get(0), clear.get(1), clear.get(2), clear.get(3));
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
                GL11.glViewport(viewport.get(0), viewport.get(1), viewport.get(2), viewport.get(3));
            }
        } finally {
            RenderSystem.setProjectionMatrix(projection, sorting);
            Platform.restoreInverseView(inverseView);
            RenderSystem.setShaderLights(light0, light1);
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
            RenderSystem.setShaderColor(color[0], color[1], color[2], color[3]);
        }
    }

    private static void render(Wanted wanted) {
        GltfModel model = wanted.subject.model;
        GltfRenderOptions options = wanted.subject.options;
        int tile = acquire();
        if (tile < 0) return;
        int x = tile % COLUMNS * TILE, y = tile / COLUMNS * TILE;
        GL11.glViewport(x, y, TILE, TILE);
        GL11.glScissor(x, y, TILE, TILE);
        GL11.glClearColor(0, 0, 0, 0);
        RenderSystem.depthMask(true);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        GltfBounds bounds = model.renderBounds(options);
        Vector3f min = bounds.minimum(), max = bounds.maximum();
        float radius = Math.max(1e-6F, min.distance(max) * 0.5F);
        Matrix3f basis = basis(direction(wanted.view % VIEWS));
        // A long lens keeps the world shading path, which treats orthographic projections as a GUI.
        RenderSystem.setProjectionMatrix(new Matrix4f().perspective(2 * (float) Math.atan(MARGIN / CAMERA_DISTANCE), 1,
                CAMERA_DISTANCE - 1.2F, CAMERA_DISTANCE + 1.2F), com.mojang.blaze3d.vertex.VertexSorting.DISTANCE_TO_ORIGIN);
        Platform.replaceInverseView(new Matrix3f(basis).transpose());
        var level = Minecraft.getInstance().level;
        Platform.levelLights(new Matrix4f().set3x3(basis), level != null && level.effects().constantAmbientLight());
        Matrix4f pose = new Matrix4f().translation(0, 0, -CAMERA_DISTANCE).mul(new Matrix4f().set3x3(basis))
                .rotate(rotation(wanted.view / VIEWS)).scale(1 / radius)
                .translate(-(min.x + max.x) * 0.5F, -(min.y + max.y) * 0.5F, -(min.z + max.z) * 0.5F);
        GltfNativeBatch batch = new GltfNativeBatch();
        batch.add(model, pose, 0, OverlayTexture.NO_OVERLAY, options);
        batch.flushFullLight();
        OWNERS[tile] = wanted.subject;
        OWNED[tile] = wanted.view;
        USED[tile] = GltfFrame.index();
        wanted.subject.tiles.put(wanted.view, tile);
    }

    private static int acquire() {
        int oldest = 0;
        for (int tile = 0; tile < OWNERS.length; tile++) {
            if (OWNERS[tile] == null) return tile;
            if (USED[tile] < USED[oldest]) oldest = tile;
        }
        // Replacing a picture that is still on screen would only cause endless rebuilding.
        if (GltfFrame.index() - USED[oldest] < 30) return -1;
        OWNERS[oldest].tiles.remove(OWNED[oldest]);
        OWNERS[oldest] = null;
        return oldest;
    }

    private static void allocate() {
        if (texture != 0) return;
        vertexArray = GlStateManager._glGenVertexArrays();
        int unpack = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        int buffer = GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING);
        texture = GL11.glGenTextures();
        if (unpack != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        GlStateManager._bindTexture(texture);
        for (int level = 0; level < LEVELS; level++) {
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, level, GL11.GL_RGBA8, SIZE >> level, SIZE >> level, 0, GL11.GL_RGBA,
                    GL11.GL_UNSIGNED_BYTE, (java.nio.ByteBuffer) null);
        }
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, LEVELS - 1);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        if (unpack != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpack);
        depth = GL30.glGenRenderbuffers();
        GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, depth);
        GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER, org.lwjgl.opengl.GL14.GL_DEPTH_COMPONENT24, SIZE, SIZE);
        GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, buffer);
        framebuffer = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
        GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL30.GL_RENDERBUFFER, depth);
        if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("Impostor framebuffer is incomplete");
        }
    }

    static void flush(Matrix4f view) {
        if (INSTANCES.isEmpty()) return;
        try (GltfNativeState ignored = new GltfNativeState()) {
            Minecraft.getInstance().gameRenderer.lightTexture().turnOnLightLayer();
            var shader = GltfShaders.impostorShader();
            RenderSystem.setShaderTexture(0, texture);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.disableCull();
            RenderSystem.disableBlend();
            int limit = GltfInstanceBuffer.maxInstances() * 32;
            for (int start = 0; start < INSTANCES.size(); start += limit) {
                int size = Math.min(limit, INSTANCES.size() - start);
                int data = GltfInstanceBuffer.upload(INSTANCES.elements(), start, size);
                GltfGpuBuffer.bindState(view, RenderSystem.getProjectionMatrix(), shader);
                shader.apply();
                // ShaderInstance numbers texture units by position in the JSON sampler list.
                GlStateManager._activeTexture(GL13.GL_TEXTURE2);
                int previous = GL11.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER);
                try {
                    GlStateManager._glBindVertexArray(vertexArray);
                    GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, data);
                    GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, size / 8);
                    GltfRenderMetrics.draw(size / 8);
                    GltfRenderMetrics.triangles(size / 4);
                } finally {
                    GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, previous);
                    GltfInstanceBuffer.submitted(data);
                    shader.clear();
                }
            }
        } finally {
            INSTANCES.clear();
        }
    }

    static void invalidate(ResourceLocation id) {
        for (int tile = 0; tile < OWNERS.length; tile++) {
            if (OWNERS[tile] == null || !OWNERS[tile].model.usesTexture(id)) continue;
            OWNERS[tile].tiles.remove(OWNED[tile]);
            OWNERS[tile] = null;
        }
    }

    static int storageBytes() {
        return texture == 0 ? 0 : SIZE * SIZE * 4 + SIZE * SIZE * 4 * 21 / 16;
    }

    private static void clearTiles() {
        SUBJECTS.clear();
        WANTED.clear();
        Arrays.fill(OWNERS, null);
        INSTANCES.clear();
        lastModel = null;
        lastOptions = null;
        lastSubject = null;
    }

    static void clear() {
        clearTiles();
        if (vertexArray != 0) GlStateManager._glDeleteVertexArrays(vertexArray);
        if (framebuffer != 0) GL30.glDeleteFramebuffers(framebuffer);
        if (depth != 0) GL30.glDeleteRenderbuffers(depth);
        if (texture != 0) GlStateManager._deleteTexture(texture);
        vertexArray = framebuffer = depth = texture = 0;
        unavailable = false;
    }
}
