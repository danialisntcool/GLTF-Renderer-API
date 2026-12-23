package me.danialisntcool.gltfapi.client.render;

import java.util.function.Consumer;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import me.danialisntcool.gltfapi.GltfRendererApi;
import me.danialisntcool.gltfapi.client.gltf.GltfExtendedShader;
import me.danialisntcool.gltfapi.client.gltf.GltfModelShader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.slf4j.Logger;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

public final class GltfShaders {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static ShaderInstance modelShader;
    private static ShaderInstance bufferedModelShader;
    private static ShaderInstance iconShader;
    private static final Set<String> FAILED = new HashSet<>();
    private static ShaderInstance impostorShader;
    private static ShaderInstance surfaceModelShader;
    private static ShaderInstance surfaceBufferedModelShader;
    private static GltfExtendedShader extendedModelShader;
    private static GltfExtendedShader extendedBufferedModelShader;
    private static GltfExtendedShader dissolvingModelShader;

    private GltfShaders() {
    }

    private interface Factory<T extends ShaderInstance> {
        T create(ResourceProvider resources) throws IOException;
    }

    public interface Registrar {
        void register(ShaderInstance shader, Consumer<ShaderInstance> loaded);
    }

    public static void register(ResourceProvider resources, Registrar registrar) {
        release();
        try {
            registrar.register(new ShaderInstance(resources, id("gltf_icon"), DefaultVertexFormat.POSITION_TEX),
                    shader -> iconShader = shader);
            registrar.register(createModel(resources, false), shader -> {
                modelShader = shader;
                LOGGER.info("Registered the glTF model shader");
            });
            registrar.register(createModel(resources, true), shader -> bufferedModelShader = shader);
        } catch (IOException exception) {
            String message = "Could not load the glTF model shader | Support: " + GltfRendererApi.SUPPORT_URL;
            LOGGER.error(message, exception);
            throw new IllegalStateException(message, exception);
        }
    }

    private static void release() {
        for (ShaderInstance shader : new ShaderInstance[]{impostorShader, surfaceModelShader, surfaceBufferedModelShader,
                extendedModelShader, extendedBufferedModelShader, dissolvingModelShader}) {
            if (shader != null) shader.close();
        }
        impostorShader = surfaceModelShader = surfaceBufferedModelShader = null;
        extendedModelShader = extendedBufferedModelShader = dissolvingModelShader = null;
        FAILED.clear();
    }

    // Called while the loading screen is up, so the first draw in the world does not wait for the driver.
    public static void prepare(boolean surface, boolean layered, boolean dissolving, boolean impostors) {
        if (surface) {
            surfaceModelShader();
            surfaceBufferedModelShader();
        }
        if (layered) {
            extendedModelShader();
            extendedBufferedModelShader();
        }
        if (dissolving) dissolvingModelShader();
        if (impostors) impostorShader();
    }

    private static <T extends ShaderInstance> T optional(String name, Factory<T> factory) {
        var resources = Minecraft.getInstance().getResourceManager();
        if (resources == null || FAILED.contains(name)) return null;
        try {
            return factory.create(resources);
        } catch (IOException | RuntimeException failure) {
            FAILED.add(name);
            LOGGER.error("The {} shader does not work on this graphics driver, so a simpler one is used. Support: {}",
                    name, GltfRendererApi.SUPPORT_URL, failure);
            return null;
        }
    }

    private static ResourceLocation id(String name) {
        return ResourceLocation.fromNamespaceAndPath(GltfRendererApi.MOD_ID, name);
    }

    private static VertexFormat extended(boolean buffered) {
        return buffered ? GltfVertexFormats.BUFFERED_EXTENDED : GltfVertexFormats.EXTENDED_MODEL;
    }

    public static ShaderInstance createModel(ResourceProvider resources, boolean buffered) throws IOException {
        return new GltfModelShader(resources, id(buffered ? "gltf_buffered_model" : "gltf_model"),
                buffered ? GltfVertexFormats.BUFFERED_PBR : GltfVertexFormats.SKINNED_MODEL);
    }

    public static ShaderInstance createImpostor(ResourceProvider resources) throws IOException {
        return new ShaderInstance(resources, id("gltf_impostor"), DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP);
    }

    public static ShaderInstance createSurface(ResourceProvider resources, boolean buffered) throws IOException {
        return new GltfModelShader(resources, id(buffered ? "gltf_surface_buffered_model" : "gltf_surface_model"), extended(buffered));
    }

    public static GltfExtendedShader createExtended(ResourceProvider resources, boolean buffered) throws IOException {
        return new GltfExtendedShader(resources, id(buffered ? "gltf_extended_buffered_model" : "gltf_extended_model"), extended(buffered));
    }

    public static GltfExtendedShader createChannel(ResourceProvider resources) throws IOException {
        return new GltfExtendedShader(resources, id("gltf_channel_model"), GltfVertexFormats.EXTENDED_MODEL);
    }

    public static GltfExtendedShader createDissolving(ResourceProvider resources) throws IOException {
        return new GltfExtendedShader(resources, id("gltf_dissolving_model"), GltfVertexFormats.EXTENDED_MODEL);
    }

    public static ShaderInstance impostorShader() {
        if (impostorShader == null) impostorShader = optional("gltf_impostor", GltfShaders::createImpostor);
        return impostorShader;
    }

    public static ShaderInstance surfaceModelShader() {
        if (surfaceModelShader == null) surfaceModelShader = optional("gltf_surface_model", resources -> createSurface(resources, false));
        return surfaceModelShader == null ? modelShader() : surfaceModelShader;
    }

    public static ShaderInstance surfaceBufferedModelShader() {
        if (surfaceBufferedModelShader == null) {
            surfaceBufferedModelShader = optional("gltf_surface_buffered_model", resources -> createSurface(resources, true));
        }
        return surfaceBufferedModelShader == null ? bufferedModelShader() : surfaceBufferedModelShader;
    }

    public static ShaderInstance extendedModelShader() {
        if (extendedModelShader == null) extendedModelShader = optional("gltf_extended_model", resources -> createExtended(resources, false));
        return extendedModelShader == null ? surfaceModelShader() : extendedModelShader;
    }

    public static ShaderInstance extendedBufferedModelShader() {
        if (extendedBufferedModelShader == null) {
            extendedBufferedModelShader = optional("gltf_extended_buffered_model", resources -> createExtended(resources, true));
        }
        return extendedBufferedModelShader == null ? surfaceBufferedModelShader() : extendedBufferedModelShader;
    }

    public static ShaderInstance dissolvingModelShader() {
        if (dissolvingModelShader == null) dissolvingModelShader = optional("gltf_dissolving_model", GltfShaders::createDissolving);
        return dissolvingModelShader == null ? extendedModelShader() : dissolvingModelShader;
    }

    public static void invalidateMaterials() {
        if (extendedModelShader != null) extendedModelShader.invalidate();
        if (extendedBufferedModelShader != null) extendedBufferedModelShader.invalidate();
        if (dissolvingModelShader != null) dissolvingModelShader.invalidate();
    }

    private static ShaderInstance required(ShaderInstance shader) {
        if (shader == null) {
            throw new IllegalStateException("The glTF model shader is not loaded | Support: " + GltfRendererApi.SUPPORT_URL);
        }
        return shader;
    }

    public static ShaderInstance modelShader() {
        return required(modelShader);
    }

    public static ShaderInstance bufferedModelShader() {
        return required(bufferedModelShader);
    }

    public static ShaderInstance iconShader() {
        return required(iconShader);
    }
}
