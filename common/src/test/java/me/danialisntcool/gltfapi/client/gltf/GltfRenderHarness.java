package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.platform.Platform;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import me.danialisntcool.gltfapi.api.client.GltfApi;
import me.danialisntcool.gltfapi.api.client.GltfModelHandle;
import me.danialisntcool.gltfapi.api.client.GltfRenderContext;
import me.danialisntcool.gltfapi.api.client.GltfRenderMode;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import me.danialisntcool.gltfapi.client.render.GltfShaders;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.util.profiling.InactiveProfiler;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryStack;
import sun.misc.Unsafe;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

final class GltfRenderHarness implements AutoCloseable {
    final Path pack = Files.createTempDirectory("gltf-render-test");
    final ResourceProvider resources;
    final TextureTarget canvas;
    final TextureManager textures;
    final MultiBufferSource.BufferSource buffers = TestPlatform.buffers(4096);
    final Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(45), 1, 0.05F, 200);
    private final ShaderInstance impostor;
    private final Object previousMinecraft;
    private final Object[] previousShaders = new Object[SHADER_FIELDS.length];
    private final ShaderInstance[] shaders = new ShaderInstance[2];
    final DynamicTexture light = new DynamicTexture(16, 16, false);
    private static final String[] SHADER_FIELDS = {"modelShader", "bufferedModelShader", "surfaceModelShader", "surfaceBufferedModelShader",
            "extendedModelShader", "extendedBufferedModelShader", "dissolvingModelShader"};

    GltfRenderHarness(int size) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        var bootstrap = net.minecraft.server.Bootstrap.class.getDeclaredField("isBootstrapped");
        bootstrap.setAccessible(true);
        bootstrap.setBoolean(null, true);
        Class.forName("net.minecraft.core.registries.BuiltInRegistries");
        TestPlatform.noMods();

        Unsafe unsafe = unsafe();
        Minecraft minecraft = (Minecraft) unsafe.allocateInstance(Minecraft.class);
        previousMinecraft = get(Minecraft.class, null, "instance");
        set(Minecraft.class, null, "instance", minecraft);
        textures = new TextureManager(ResourceManager.Empty.INSTANCE);
        set(Minecraft.class, minecraft, "textureManager", textures);
        GameRenderer renderer = (GameRenderer) unsafe.allocateInstance(GameRenderer.class);
        LightTexture lightTexture = (LightTexture) unsafe.allocateInstance(LightTexture.class);
        ResourceLocation lightLocation = ResourceLocation.fromNamespaceAndPath("test", "light");
        light.getPixels().fillRect(0, 0, 16, 16, -1);
        light.upload();
        textures.register(lightLocation, light);
        set(LightTexture.class, lightTexture, "lightTextureLocation", lightLocation);
        set(LightTexture.class, lightTexture, "minecraft", minecraft);
        set(GameRenderer.class, renderer, "lightTexture", lightTexture);
        set(GameRenderer.class, renderer, "overlayTexture", new OverlayTexture());
        set(Minecraft.class, minecraft, "gameRenderer", renderer);
        Object renderBuffers = unsafe.allocateInstance(net.minecraft.client.renderer.RenderBuffers.class);
        set(net.minecraft.client.renderer.RenderBuffers.class, renderBuffers, "bufferSource", buffers);
        set(Minecraft.class, minecraft, "renderBuffers", renderBuffers);
        Object window = unsafe.allocateInstance(com.mojang.blaze3d.platform.Window.class);
        set(com.mojang.blaze3d.platform.Window.class, window, "framebufferWidth", size);
        set(com.mojang.blaze3d.platform.Window.class, window, "framebufferHeight", size);
        set(Minecraft.class, minecraft, "window", window);
        try (var file = GltfRenderHarness.class.getResourceAsStream("/assets/" + GltfRenderer.WHITE_TEXTURE.getNamespace() + "/" + GltfRenderer.WHITE_TEXTURE.getPath())) {
            textures.register(GltfRenderer.WHITE_TEXTURE, new DynamicTexture(NativeImage.read(java.util.Objects.requireNonNull(file, "The white texture is missing"))));
        }

        resources = location -> {
            String path = "/assets/" + location.getNamespace() + "/" + location.getPath();
            return GltfRenderHarness.class.getResource(path) == null ? Optional.empty()
                    : Optional.of(new Resource(TestPlatform.pack("test", pack), () -> GltfRenderHarness.class.getResourceAsStream(path)));
        };
        for (int index = 0; index < SHADER_FIELDS.length; index++) previousShaders[index] = get(GltfShaders.class, null, SHADER_FIELDS[index]);
        shaders[0] = GltfShaders.createModel(resources, false);
        shaders[1] = GltfShaders.createModel(resources, true);
        set(GltfShaders.class, null, SHADER_FIELDS[0], shaders[0]);
        set(GltfShaders.class, null, SHADER_FIELDS[1], shaders[1]);
        set(GltfShaders.class, null, SHADER_FIELDS[2], GltfShaders.createSurface(resources, false));
        set(GltfShaders.class, null, SHADER_FIELDS[3], GltfShaders.createSurface(resources, true));
        set(GltfShaders.class, null, SHADER_FIELDS[4], GltfShaders.createExtended(resources, false));
        set(GltfShaders.class, null, SHADER_FIELDS[5], GltfShaders.createExtended(resources, true));
        set(GltfShaders.class, null, SHADER_FIELDS[6], GltfShaders.createDissolving(resources));

        impostor = GltfShaders.createImpostor(resources);
        set(GltfShaders.class, null, "impostorShader", impostor);
        canvas = new TextureTarget(size, size, true, false);
        Platform.resetModelView();
        Platform.replaceInverseView(new org.joml.Matrix3f());
        RenderSystem.setShaderColor(1, 1, 1, 1);
        RenderSystem.setShaderFogStart(1000);
        RenderSystem.setShaderFogEnd(2000);
        RenderSystem.setShaderLights(new Vector3f(0.4F, 0.8F, 0.6F).normalize(), new Vector3f(-0.6F, 0.4F, 0.5F).normalize());
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        begin(0.1F, 0.1F, 0.1F);
    }

    GltfModelManager reload() {
        var manager = GltfModelManager.getInstance();
        try (var resources = new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(TestPlatform.pack("test", pack)))) {
            manager.reload(net.minecraft.server.packs.resources.PreparableReloadListener.PreparationBarrier.class.cast(
                    (net.minecraft.server.packs.resources.PreparableReloadListener.PreparationBarrier)
                            java.util.concurrent.CompletableFuture::completedFuture), resources, InactiveProfiler.INSTANCE,
                    InactiveProfiler.INSTANCE, Runnable::run, Runnable::run).join();
        }
        return manager;
    }

    static GltfModelHandle model(String name) {
        return GltfApi.model(ResourceLocation.fromNamespaceAndPath("test", "models/gltf/" + name));
    }

    void begin(float red, float green, float blue) {
        canvas.setClearColor(red, green, blue, 1);
        RenderSystem.depthMask(true);
        canvas.clear(false);
        canvas.bindWrite(true);
        RenderSystem.enableDepthTest();
        // Vanilla shaders leave their blend mode in this cache, as they do before models in a real frame.
        new com.mojang.blaze3d.shaders.BlendMode(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, org.lwjgl.opengl.GL14.GL_FUNC_ADD).apply();
        RenderSystem.disableBlend();
        RenderSystem.setProjectionMatrix(projection, VertexSorting.DISTANCE_TO_ORIGIN);
        GltfWorldQueue.beginFrame();
    }

    GltfRenderContext context(Matrix4f pose, GltfRenderOptions options, GltfRenderMode mode) {
        PoseStack stack = new PoseStack();
        Platform.multiply(stack, pose);
        return new GltfRenderContext(stack, buffers, 0x00f000f0, OverlayTexture.NO_OVERLAY, options).withRenderMode(mode);
    }

    void draw(String name, Matrix4f pose, GltfRenderOptions options, GltfRenderMode mode) {
        if (GltfApi.draw(model(name), context(pose, options, mode)) == me.danialisntcool.gltfapi.api.client.GltfDrawResult.NOT_LOADED) {
            throw new IllegalStateException("Model did not render: " + name + " " + GltfApi.loadFailure(model(name)));
        }
        buffers.endBatch();
    }

    void draw(String name, Matrix4f pose) {
        draw(name, pose, GltfRenderOptions.DEFAULT, GltfRenderMode.NATIVE);
    }

    void drawBuffered(String name, Matrix4f pose, GltfRenderOptions options) {
        GltfApi.renderBuffered(model(name), context(pose, options, GltfRenderMode.NATIVE));
        buffers.endBatch();
    }

    float[] pixel(float u, float v) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var pixel = stack.mallocFloat(4);
            GL11.glReadPixels((int) (u * canvas.width), (int) (v * canvas.height), 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixel);
            return new float[]{pixel.get(0), pixel.get(1), pixel.get(2), pixel.get(3)};
        }
    }

    NativeImage image() {
        NativeImage image = new NativeImage(canvas.width, canvas.height, false);
        RenderSystem.bindTexture(canvas.getColorTextureId());
        image.downloadTexture(0, false);
        image.flipY();
        return image;
    }

    void save(String name) throws IOException {
        String folder = System.getProperty("gltf.test.captures");
        if (folder == null) return;
        Files.createDirectories(Path.of(folder));
        try (NativeImage image = image()) {
            for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
                image.setPixelRGBA(x, y, image.getPixelRGBA(x, y) | 0xff000000);
            }
            image.writeToFile(Path.of(folder, name + ".png"));
        }
    }

    static double difference(NativeImage a, NativeImage b) {
        long total = 0;
        for (int y = 0; y < a.getHeight(); y++) for (int x = 0; x < a.getWidth(); x++) {
            int p = a.getPixelRGBA(x, y), q = b.getPixelRGBA(x, y);
            for (int shift = 0; shift < 24; shift += 8) total += Math.abs((p >>> shift & 255) - (q >>> shift & 255));
        }
        return total / (3.0 * a.getWidth() * a.getHeight());
    }

    static void check(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }

    void checkErrors(String stage) {
        int error = GL11.glGetError();
        check(error == 0, stage + " GL error 0x" + Integer.toHexString(error));
    }

    static Object get(Class<?> type, Object target, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    static void set(Class<?> type, Object target, String name, Object value) throws Exception {
        Field field = type.getDeclaredField(name);
        Unsafe unsafe = unsafe();
        if (value instanceof Integer number && field.getType() == int.class) unsafe.putInt(target, unsafe.objectFieldOffset(field), number);
        else if (target == null) unsafe.putObject(unsafe.staticFieldBase(field), unsafe.staticFieldOffset(field), value);
        else unsafe.putObject(target, unsafe.objectFieldOffset(field), value);
    }

    static Unsafe unsafe() throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (Unsafe) field.get(null);
    }

    @Override
    public void close() throws Exception {
        Files.walk(pack).sorted(java.util.Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
        Files.createDirectories(pack);
        reload();
        GltfRenderer.clearStateCaches();
        Files.deleteIfExists(pack);
        for (int index = 0; index < SHADER_FIELDS.length; index++) {
            ((ShaderInstance) get(GltfShaders.class, null, SHADER_FIELDS[index])).close();
            set(GltfShaders.class, null, SHADER_FIELDS[index], previousShaders[index]);
        }
        impostor.close();
        set(GltfShaders.class, null, "impostorShader", null);
        canvas.destroyBuffers();
        set(Minecraft.class, null, "instance", previousMinecraft);
    }
}
