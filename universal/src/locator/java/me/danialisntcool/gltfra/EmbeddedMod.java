package me.danialisntcool.gltfra;

import cpw.mods.jarhandling.SecureJar;
import cpw.mods.niofs.union.UnionFileSystem;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipFile;

// The release JAR holds one complete mod per Minecraft version in its own folder.
record EmbeddedMod(Path jar, Path folder) {
    // Only one locator runs when several versions are installed, so it hands over all of them. The loader keeps the newest.
    static List<EmbeddedMod> all(Path mods, String version) {
        String name = "META-INF/gltfra/" + version;
        List<EmbeddedMod> found = new ArrayList<>();
        EmbeddedMod own = own(name);
        found.add(own);
        if (!Files.isDirectory(mods)) return found;
        try (var files = Files.newDirectoryStream(mods, file -> file.getFileName().toString().toLowerCase(Locale.ROOT).matches(".*gltfra.*[.]jar"))) {
            for (Path file : files) {
                if (contains(file, name) && !Files.isSameFile(file, own.jar)) found.add(new EmbeddedMod(file, SecureJar.from(file).getPath(name)));
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Could not look for other glTF Renderer API files in " + mods, failure);
        }
        return found;
    }

    private static EmbeddedMod own(String name) {
        try {
            Path root = Path.of(EmbeddedMod.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path folder = root.resolve(name);
            if (!Files.isDirectory(folder)) throw new IllegalStateException("The glTF Renderer API file is incomplete. Download it again");
            return new EmbeddedMod(((UnionFileSystem) root.getFileSystem()).getPrimaryPath(), folder);
        } catch (URISyntaxException failure) {
            throw new IllegalStateException("Could not open the glTF Renderer API file", failure);
        }
    }

    // A damaged file is left to the loader, which reports it.
    private static boolean contains(Path file, String name) {
        try (var zip = new ZipFile(file.toFile())) {
            return zip.getEntry(name + "/META-INF/MANIFEST.MF") != null;
        } catch (IOException damaged) {
            return false;
        }
    }
}
