package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.lwjgl.opengl.GL11;
import net.minecraft.resources.ResourceLocation;
import java.util.HashSet;
import java.util.List;

final class GltfMaterialCacheSmoke {
    static void verify(GltfRenderHarness h, List<String> errors) throws Exception {
        var type = GltfShaderMaterialTextures.class;
        var initialized = type.getDeclaredField("initialized");
        var available = type.getDeclaredField("available");
        initialized.setAccessible(true);
        available.setAccessible(true);
        boolean oldInit = initialized.getBoolean(null), oldAvailable = available.getBoolean(null);
        initialized.setBoolean(null, true);
        available.setBoolean(null, true);
        var source = ResourceLocation.fromNamespaceAndPath("test", "material");
        var info = new GltfTextureInfo(source, 0, 0, 0, 1, 1, 0, GltfSampler.DEFAULT);
        var texture = new DynamicTexture(1024, 1024, true);
        texture.getPixels().fillRect(0, 0, 1024, 1024, 0xffff8080);
        texture.upload();
        h.textures.register(source, texture);
        try {
            verifyUvTransform(h, errors);
            verifyGlowHue(h, errors);
            var ids = new HashSet<ResourceLocation>();
            for (int i = 0; i < 10; i++) ids.add(GltfShaderMaterialTextures.texture(material(info, i / 10f), source));
            ids.remove(source);
            if (ids.size() != 10) errors.add("1024 maps resident " + ids.size() + "/10");
            GltfShaderMaterialTextures.clear();
            ids.clear();
            int specular = 0;
            for (int i = 0; i < 30; i++) {
                GltfFrame.begin();
                var id = GltfShaderMaterialTextures.texture(material(info, i / 30f), source);
                if (id.equals(source)) { errors.add("glow lost maps at frame " + i); break; }
                ids.add(id);
                var generated = (GltfShaderMaterialTextures.MaterialTexture) h.textures.getTexture(id);
                var map = generated.map(false);
                specular = map.getId();
                map.bind();
                int w = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
                int hgt = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
                try (var pixels = new NativeImage(w, hgt, false)) {
                    pixels.downloadTexture(0, false);
                    int actual = pixels.getPixelRGBA(0, 0) >>> 24;
                    if (Math.abs(actual - Math.round(i / 30f * 254)) > 1) errors.add("stale glow at frame " + i);
                }
            }
            if (ids.size() > 2) errors.add("glow created " + ids.size() + " textures");
            GltfShaderMaterialTextures.invalidate(source);
            var bytes = type.getDeclaredField("bytes");
            bytes.setAccessible(true);
            if (GL11.glIsTexture(specular) || bytes.getLong(null) != 0) errors.add("invalidation leaked maps");
            var budget = type.getDeclaredField("budget");
            budget.setAccessible(true);
            budget.setLong(null, 4092);
            var a = material(info, 0);
            var b = material(info, 1);
            if (GltfShaderMaterialTextures.texture(a, source).equals(source)) errors.add("maps failed to scale down");
            if (!GltfShaderMaterialTextures.texture(b, source).equals(source)) errors.add("overwrote an active map");
            GltfFrame.begin();
            if (GltfShaderMaterialTextures.texture(b, source).equals(source)) errors.add("denied map never retried");
        } finally {
            GltfShaderMaterialTextures.clear();
            h.textures.release(source);
            initialized.setBoolean(null, oldInit);
            available.setBoolean(null, oldAvailable);
        }
    }

    private static void verifyUvTransform(GltfRenderHarness h, List<String> errors) {
        var id = ResourceLocation.fromNamespaceAndPath("test", "glow");
        var nearest = new GltfSampler(GL11.GL_NEAREST, GL11.GL_NEAREST, GL11.GL_REPEAT, GL11.GL_REPEAT);
        var base = new GltfTextureInfo(id, 0, 0.125f, 0.25f, 1, 1, 0, nearest);
        var glow = new GltfTextureInfo(id, 0, 0, 0, 1, 1, (float) Math.PI / 2, nearest);
        var material = new GltfMaterial(base, null, null, null, glow, 1, 1, 1, 1, 0, 0.5f, 1, 1, 1, 0, 0,
                GltfMaterial.AlphaMode.OPAQUE, 0.5f, false, false);
        var source = new DynamicTexture(16, 16, true);
        h.textures.register(id, source);
        try (var pixels = new NativeImage(16, 16, false)) {
            for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++)
                source.getPixels().setPixelRGBA(x, y, 0xff000000 | x + 16 * y);
            source.upload();
            source.bind();
            nearest.apply(false);
            var location = GltfShaderMaterialTextures.texture(material, id);
            var texture = (GltfShaderMaterialTextures.MaterialTexture) h.textures.getTexture(location);
            texture.map(false).bind();
            if (GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH) != 16
                    || GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT) != 16)
                throw new AssertionError("Unexpected glow map size");
            pixels.downloadTexture(0, false);
            var sampler = GltfMaterialReference.sampler(source.getPixels(), glow, base, -1);
            for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
                float red = linear((sampler.sample((x + 0.5f) / 16, (y + 0.5f) / 16) & 255) / 255f);
                int expected = GltfMaterialReference.encodeSpecular(0.5f, 0, red, true);
                if (Math.abs((expected >>> 24) - (pixels.getPixelRGBA(x, y) >>> 24)) > 1) {
                    errors.add("glow UV mismatch at " + x + ", " + y);
                    return;
                }
            }
        } finally {
            GltfShaderMaterialTextures.invalidate(id);
            h.textures.release(id);
        }
    }

    private static float linear(float value) {
        return value <= 0.04045f ? value / 12.92f : (float) Math.pow((value + 0.055) / 1.055, 2.4);
    }

    private static int[] bake(GltfRenderHarness h, GltfMaterial material, ResourceLocation fallback) {
        var texture = (GltfShaderMaterialTextures.MaterialTexture) h.textures.getTexture(GltfShaderMaterialTextures.texture(material, fallback));
        int[] result = new int[2];
        for (int map = 0; map < 2; map++) {
            if (map == 0) texture.bind(); else texture.map(false).bind();
            int w = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
            int height = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
            try (var pixels = new NativeImage(w, height, false)) {
                pixels.downloadTexture(0, false);
                result[map] = pixels.getPixelRGBA(0, 0);
            }
        }
        return result;
    }

    // A pack shows albedo times strength, so the two maps together must give back the authored light.
    private static void verifyGlowHue(GltfRenderHarness h, List<String> errors) {
        var id = ResourceLocation.fromNamespaceAndPath("test", "screen");
        var info = new GltfTextureInfo(id, 1, 0, 0, 1, 1, 0, GltfSampler.DEFAULT);
        var source = new DynamicTexture(16, 16, true);
        h.textures.register(id, source);
        try {
            source.getPixels().fillRect(0, 0, 16, 16, -1);
            source.upload();
            for (float[] body : new float[][]{{0, 0, 0}, {0.02f, 0.02f, 0.02f}, {1, 1, 1}}) {
                int[] maps = bake(h, new GltfMaterial(null, null, null, null, null, body[0], body[1], body[2], 1, 0, 1, 1, 1, 1, 0.5f, 0.1f,
                        GltfMaterial.AlphaMode.OPAQUE, 0.5f, false, false), id);
                float strength = (maps[1] >>> 24) / 254f;
                for (int channel = 0; channel < 3; channel++) {
                    float shown = linear((maps[0] >>> channel * 8 & 255) / 255f) * strength;
                    if (Math.abs(shown - new float[]{1, 0.5f, 0.1f}[channel]) > 0.02f) errors.add("glow channel " + channel + " shows " + shown);
                }
            }
            int[] dim = bake(h, new GltfMaterial(null, null, null, null, null, 0.5f, 0.5f, 0.5f, 1, 0, 1, 1, 1, 0, 0, 0,
                    GltfMaterial.AlphaMode.OPAQUE, 0.5f, false, false), id);
            if (dim[0] != -1) errors.add("a plain material changed its base map to " + Integer.toHexString(dim[0]));
            int[] split = bake(h, new GltfMaterial(null, null, null, null, info, 1, 1, 1, 1, 0, 1, 1, 1, 1, 1, 1,
                    GltfMaterial.AlphaMode.OPAQUE, 0.5f, false, false), id);
            if (split[1] >>> 24 != 0) errors.add("a glow map on another UV set lit the whole part");
        } finally {
            GltfShaderMaterialTextures.invalidate(id);
            h.textures.release(id);
        }
    }

    private static GltfMaterial material(GltfTextureInfo normal, float red) {
        return new GltfMaterial(null, null, normal, null, null, 1, 1, 1, 1, 0, 0.3f, 1, 1, red, 0, 0,
                GltfMaterial.AlphaMode.OPAQUE, 0.5f, false, false);
    }
}
