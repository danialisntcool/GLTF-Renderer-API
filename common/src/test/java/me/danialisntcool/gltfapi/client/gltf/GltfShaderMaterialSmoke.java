package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.AbstractTexture;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;


public final class GltfShaderMaterialSmoke {
    public static void verify() throws Exception {
        verifySampling();
        verifyMapCoordinates();
        var material = new GltfMaterial(null, null, null, null, null,
                1, 1, 1, 1, 1, 0.2f, 1, 1, 0, 0, 0, GltfMaterial.AlphaMode.OPAQUE, 0.5f, false, false);
        int normalPixel = 0xffff7f80;
        int specularPixel = GltfMaterialReference.encodeSpecular(0.2F, 1, 0, true);
        var key = new GltfShaderMaterialTextures.Key(material,
                me.danialisntcool.gltfapi.client.GltfClientConfig.ShaderMaterialFormat.LAB_PBR);
        try (GltfNativeState ignored = new GltfNativeState();
             var texture = new GltfShaderMaterialTextures.MaterialTexture(new GltfMaterialBaker.Sources(material), key);
             NativeImage image = new NativeImage(16, 16, false)) {
            texture.setFilter(false, false);
            if (GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER) != GltfSampler.DEFAULT.minFilter()
                    || GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LOD) < 1
                    || GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 1, GL11.GL_TEXTURE_WIDTH) != 8)
                throw new IllegalStateException("Shader material lost its sampler or mipmaps during RenderType filtering");
            for (boolean isNormal : new boolean[]{true, false}) {
                AbstractTexture generated = texture.map(isNormal);
                try {
                    generated.bind();
                    image.downloadTexture(0, false);
                    if (image.getPixelRGBA(0, 0) != (isNormal ? normalPixel : specularPixel)
                            || GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LOD) < 1
                            || GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 1, GL11.GL_TEXTURE_WIDTH) != 8)
                        throw new IllegalStateException("Shader material map changed channel encoding or omitted mipmaps");
                } finally {
                    generated.close();
                    generated.releaseId();
                }
            }
            verifyShaderMod(texture, normalPixel, specularPixel);
            if (GL11.glGetError() != GL11.GL_NO_ERROR) throw new IllegalStateException("Shader material upload GL error");
            System.out.println("Shader material GPU regression passed: normal/specular channel encoding, mipmaps and preserved glTF filtering");
        } finally {
            GltfMaterialBaker.clear();
        }
    }

    private static void verifyMapCoordinates() {
        var id = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("test", "map");
        var base = new GltfTextureInfo(id, 0, 0.1F, 0.2F, 1, 1, 0, GltfSampler.DEFAULT);
        var info = new GltfTextureInfo(id, 0, 0, 0, 1, 1, (float) Math.PI / 2, GltfSampler.DEFAULT);
        try (var image = new NativeImage(4, 4, true)) {
            image.setPixelRGBA(1, 2, 0xff335577);
            var map = GltfMaterialReference.sampler(image, info, base, -1);
            if (map.sample(0.475F, 0.575F) != 0xff335577)
                throw new IllegalStateException("Incorrect base inversion, map rotation or repeat wrapping");
            var zero = new GltfTextureInfo(id, 0, 0, 0, 0, 1, 0, GltfSampler.DEFAULT);
            if (GltfMaterialReference.sampler(image, info, zero, 17).sample(0, 0) != 17)
                throw new IllegalStateException("Degenerate base UVs did not use fallback");
        }
    }

    private static void verifySampling() throws Exception {
        var nearest = new GltfSampler(GL11.GL_NEAREST, GL11.GL_NEAREST, GL12.GL_CLAMP_TO_EDGE, GL11.GL_REPEAT);
        try (GltfNativeState ignored = new GltfNativeState();
             var image = new GltfTextureDecoder.Decoded(GltfTextureLayout.rgba(1025, 17), 0, GL11.GL_RGBA8,
                     false, new java.nio.ByteBuffer[]{java.nio.ByteBuffer.allocateDirect(1025 * 17 * 4)}, () -> {})) {
            try (var texture = GltfTextureDecoder.upload(image, GltfSampler.DEFAULT)) {
                texture.bind();
                for (int pass = 0; pass < 2; pass++) {
                    if (pass == 1) texture.setFilter(false, false);
                    if (GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER) != GL11.GL_LINEAR_MIPMAP_LINEAR
                            || GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LOD) < 10
                            || GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 10, GL11.GL_TEXTURE_WIDTH) != 1
                            || GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 10, GL11.GL_TEXTURE_HEIGHT) != 1)
                        throw new IllegalStateException("Distant glTF texture cannot sample its full mip chain");
                }
            }
            try (var texture = GltfTextureDecoder.upload(image, nearest)) {
                texture.setFilter(true, true);
                if (GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER) != GL11.GL_NEAREST
                        || GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S) != GL12.GL_CLAMP_TO_EDGE
                        || GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 1, GL11.GL_TEXTURE_WIDTH) != 0)
                    throw new IllegalStateException("Explicit non-mipmapped glTF sampler was overridden");
            }
        }
    }

    private static void verifyShaderMod(AbstractTexture texture, int normal, int specular) throws Exception {
        String name = me.danialisntcool.gltfapi.client.platform.Platform.SHADER_MOD_NAME;
        String path = System.getenv("GLTF_" + name.toUpperCase(java.util.Locale.ROOT) + "_TEST_JAR");
        if (path == null || path.isBlank()) return;
        try (var classLoader = new java.net.URLClassLoader(new java.net.URL[]{java.nio.file.Path.of(path).toUri().toURL()},
                GltfShaderMaterialSmoke.class.getClassLoader())) {
            GltfShaderMaterialTextures.register(classLoader);
            String loaderName = "net.irisshaders.iris." + (name.equals("Iris") ? "" : "texture.") + "pbr.loader.PBRTextureLoader";
            Class<?> registry = classLoader.loadClass(loaderName + "Registry");
            Class<?> loaderType = classLoader.loadClass(loaderName);
            Class<?> consumerType = classLoader.loadClass(loaderName + "$PBRTextureConsumer");
            Object loader = registry.getMethod("getLoader", Class.class)
                    .invoke(registry.getField("INSTANCE").get(null), texture.getClass());
            AbstractTexture[] maps = new AbstractTexture[2];
            Object consumer = java.lang.reflect.Proxy.newProxyInstance(classLoader, new Class<?>[]{consumerType},
                    (proxy, method, args) -> {
                        if (method.getName().equals("acceptNormalTexture")) maps[0] = (AbstractTexture) args[0];
                        if (method.getName().equals("acceptSpecularTexture")) maps[1] = (AbstractTexture) args[0];
                        return null;
                    });
            try {
                loaderType.getMethod("load", AbstractTexture.class, net.minecraft.server.packs.resources.ResourceManager.class,
                        consumerType).invoke(loader, texture, null, consumer);
                try (NativeImage image = new NativeImage(16, 16, false)) {
                    for (int index = 0; index < maps.length; index++) {
                        if (maps[index] == null) throw new IllegalStateException(name + " did not receive the generated material map");
                        maps[index].bind();
                        image.downloadTexture(0, false);
                        if (image.getPixelRGBA(0, 0) != (index == 0 ? normal : specular))
                            throw new IllegalStateException(name + " received the wrong generated material texture");
                    }
                }
                System.out.println(name + " material bridge regression passed: actual loader registry and both GPU maps delivered");
            } finally {
                for (AbstractTexture map : maps) if (map != null) { map.close(); map.releaseId(); }
            }
        }
    }
}
