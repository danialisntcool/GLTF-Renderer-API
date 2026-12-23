package me.danialisntcool.gltfra;

import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.fml.loading.moddiscovery.AbstractJarFileModProvider;
import net.minecraftforge.forgespi.locating.IModLocator;

import java.util.List;
import java.util.Map;

public final class ForgeLocator extends AbstractJarFileModProvider implements IModLocator {
    @Override
    public List<ModFileOrException> scanMods() {
        return EmbeddedMod.all(FMLPaths.MODSDIR.get(), "gltf_renderer_api-forge-1.20.1").stream().map(mod -> createMod(mod.folder())).toList();
    }

    @Override
    public String name() {
        return "glTF Renderer API universal JAR";
    }

    @Override
    public void initArguments(Map<String, ?> arguments) {
    }
}
