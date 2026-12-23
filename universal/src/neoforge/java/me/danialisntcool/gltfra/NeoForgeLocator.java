package me.danialisntcool.gltfra;

import cpw.mods.jarhandling.JarContents;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforgespi.ILaunchContext;
import net.neoforged.neoforgespi.locating.IDiscoveryPipeline;
import net.neoforged.neoforgespi.locating.IModFileCandidateLocator;
import net.neoforged.neoforgespi.locating.IncompatibleFileReporting;
import net.neoforged.neoforgespi.locating.ModFileDiscoveryAttributes;

public final class NeoForgeLocator implements IModFileCandidateLocator {
    @Override
    public void findCandidates(ILaunchContext context, IDiscoveryPipeline pipeline) {
        for (EmbeddedMod mod : EmbeddedMod.all(FMLPaths.MODSDIR.get(), "gltf_renderer_api-neoforge-1.21.1")) {
            // Marked as known, the outer file is not read as a mod of its own. addPath would then skip the folder too.
            context.addLocated(mod.jar());
            pipeline.addJarContent(JarContents.of(mod.folder()), ModFileDiscoveryAttributes.DEFAULT, IncompatibleFileReporting.ERROR);
        }
    }

    @Override
    public String toString() {
        return "glTF Renderer API universal JAR";
    }
}
