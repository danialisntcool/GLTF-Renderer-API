package me.danialisntcool.gltfapi.client.gltf;

import java.nio.file.Path;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.PackResources;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import com.electronwill.nightconfig.core.CommentedConfig;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.vertex.BufferBuilder;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraftforge.fml.ModList;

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
        return MultiBufferSource.immediate(new BufferBuilder(bytes));
    }

    public static PackResources pack(String name, Path folder) {
        return new PathPackResources(name, folder, false);
    }

    public static void defaultConfig() {
        var config = CommentedConfig.inMemory();
        GltfClientConfig.SPEC.correct(config);
        GltfClientConfig.SPEC.setConfig(config);
    }

    public static void verifyPlatform() throws Exception {
    }

    static void verifyBulkVertices(ResourceProvider resources, TextureTarget texture, TextureTarget canvas) throws Exception {
        GltfShaderStreamSmoke.verify(resources, texture, canvas);
    }
}