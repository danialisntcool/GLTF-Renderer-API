package me.danialisntcool.gltfapi.client.gltf;

import net.neoforged.fml.config.IConfigSpec;
import java.util.Optional;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import java.nio.file.Path;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.PackResources;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import com.electronwill.nightconfig.core.CommentedConfig;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.neoforged.fml.ModList;

import java.util.List;

public final class TestPlatform {
    private TestPlatform() {
    }

    static void noMods() throws ReflectiveOperationException {
        ModList mods = ModList.of(List.of(), List.of());
        var loadedMods = ModList.class.getDeclaredMethod("setLoadedMods", List.class);
        loadedMods.setAccessible(true);
        loadedMods.invoke(mods, List.of());
    }

    static MultiBufferSource.BufferSource buffers(int bytes) {
        return MultiBufferSource.immediate(new ByteBufferBuilder(bytes));
    }

    public static PackResources pack(String name, Path folder) {
        return new PathPackResources(new PackLocationInfo(name, Component.literal(name), PackSource.DEFAULT, Optional.empty()), folder);
    }

    public static void defaultConfig() {
        net.neoforged.fml.loading.LoadingModList.of(List.of(), List.of(), List.of(), List.of(), java.util.Map.of());
        var config = CommentedConfig.inMemory();
        GltfClientConfig.SPEC.correct(config);
        try {
            var loaded = Class.forName("net.neoforged.fml.config.LoadedConfig").getDeclaredConstructors()[0];
            loaded.setAccessible(true);
            GltfClientConfig.SPEC.acceptConfig((IConfigSpec.ILoadedConfig) loaded.newInstance(config, null, null));
            stubMinecraft();
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    // Vanilla asks the window for its size on every immediate draw.
    private static void stubMinecraft() throws Exception {
        var unsafe = GltfRenderHarness.unsafe();
        Minecraft minecraft = (Minecraft) unsafe.allocateInstance(Minecraft.class);
        GltfRenderHarness.set(Minecraft.class, minecraft, "window", unsafe.allocateInstance(Window.class));
        GltfRenderHarness.set(Minecraft.class, minecraft, "mainRenderTarget", new TextureTarget(4, 4, true, false));
        GltfRenderHarness.set(Minecraft.class, null, "instance", minecraft);
    }

    public static void verifyPlatform() throws Exception {
        GltfCameraSmoke.verify();
    }

    static void verifyBulkVertices(ResourceProvider resources, TextureTarget texture, TextureTarget canvas) {
        GltfBulkVerticesSmoke.verify();
    }
}
