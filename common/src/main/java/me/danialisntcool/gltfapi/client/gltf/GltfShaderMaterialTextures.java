package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.logging.LogUtils;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import me.danialisntcool.gltfapi.generated.ModMetadata;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.slf4j.Logger;

import java.lang.reflect.Proxy;
import java.util.Objects;
import java.util.Map;

final class GltfShaderMaterialTextures {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<Key, Entry> TEXTURES = new java.util.LinkedHashMap<>(32, 0.75f, true);
    private static final java.util.Set<String> WARNINGS = new java.util.HashSet<>();
    private static final Map<Key, Long> RETRY = new java.util.LinkedHashMap<>();
    private static boolean initialized;
    private static boolean available;
    private static long bytes, budget;
    private static int sequence;

    private static final class Entry {
        final ResourceLocation location = ResourceLocation.fromNamespaceAndPath("gltf_renderer_api",
                "generated/shader_material_" + sequence++);
        final MaterialTexture texture;
        final long cost;
        long frame;

        Entry(GltfMaterialBaker.Sources sources, Key key) {
            cost = sources.cost();
            texture = new MaterialTexture(sources, key);
            try {
                Minecraft.getInstance().getTextureManager().register(location, texture);
            } catch (RuntimeException | LinkageError failure) {
                texture.close();
                throw failure;
            }
        }

        void release() {
            me.danialisntcool.gltfapi.client.render.GltfRenderTypes.forget(location);
            Minecraft.getInstance().getTextureManager().release(location);
            texture.close();
            bytes -= cost;
        }
    }

    private GltfShaderMaterialTextures() {}

    // Packs multiply emission by the base colour, so a glowing material carries its tint in the map instead of the vertices.
    static boolean bakesTint(GltfMaterial material) {
        return material.glows() && (GltfShaderPackCompat.isShaderPackInUse() || GltfShaderPackCompat.isRenderingShadowPass())
                && GltfClientConfig.SHADER_MATERIAL_FORMAT.get() != GltfClientConfig.ShaderMaterialFormat.DISABLED && initialize();
    }

    static ResourceLocation texture(GltfMaterial material, ResourceLocation fallback) {
        var format = GltfClientConfig.SHADER_MATERIAL_FORMAT.get();
        if (format == GltfClientConfig.ShaderMaterialFormat.DISABLED || !initialize()) return fallback;
        Key key = new Key(material, format);
        long frame = GltfFrame.index();
        Entry entry = TEXTURES.get(key);
        if (entry != null) {
            entry.frame = frame;
            return entry.location;
        }
        Long retry = RETRY.get(key);
        if (retry != null && frame < retry) return fallback;
        RETRY.remove(key);
        try (GltfNativeState ignored = new GltfNativeState()) {
            GlStateManager._activeTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
            entry = reuse(key, frame);
            if (entry == null) {
                var sources = new GltfMaterialBaker.Sources(material);
                if (budget == 0) budget = Math.min(256 * GltfMemoryProbe.MIB, GltfMemoryProbe.detect().ceiling());
                makeRoom(sources.cost(), frame);
                while (bytes + sources.cost() > budget && sources.reduceMaps()) {
                    warn("Reducing shader map resolution to stay within the material budget", null);
                }
                if (bytes + sources.cost() > budget || TEXTURES.size() >= 512) {
                    warn("Shader material budget full, retrying after active draws finish", null);
                    retry(key, frame + 1);
                    return fallback;
                }
                entry = new Entry(sources, key);
                bytes += entry.cost;
            }
            entry.frame = frame;
            TEXTURES.put(key, entry);
            return entry.location;
        } catch (RuntimeException | LinkageError exception) {
            warn("Could not generate shader material maps, retaining base color", exception);
            retry(key, frame + 60);
            return fallback;
        }
    }

    private static void retry(Key key, long frame) {
        if (RETRY.size() >= 256) RETRY.remove(RETRY.keySet().iterator().next());
        RETRY.put(key, frame);
    }

    private static void makeRoom(long required, long frame) {
        var it = TEXTURES.values().iterator();
        while ((bytes + required > budget || TEXTURES.size() >= 512) && it.hasNext()) {
            Entry old = it.next();
            if (old.frame == frame) break;
            it.remove();
            old.release();
        }
    }

    private static Entry reuse(Key key, long frame) {
        // Never rewrite maps referenced by draws still queued this frame.
        var it = TEXTURES.entrySet().iterator();
        while (it.hasNext()) {
            var pair = it.next();
            Entry entry = pair.getValue();
            if (entry.frame == frame) break;
            Key old = pair.getKey();
            if (!key.sameSources(old)) continue;
            it.remove();
            try {
                entry.texture.update(key, key.changedMaps(old));
                return entry;
            } catch (RuntimeException | LinkageError failure) {
                entry.release();
                throw failure;
            }
        }
        return null;
    }

    private static boolean initialize() {
        if (initialized) return available;
        initialized = true;
        try {
            register(GltfShaderMaterialTextures.class.getClassLoader());
            available = true;
        } catch (ReflectiveOperationException | LinkageError exception) {
            warn("The shader-pack material bridge is unavailable, so only base colors are used", exception);
        }
        return available;
    }

    static void register(ClassLoader classLoader) throws ReflectiveOperationException {
        Class<?> registryClass = Class.forName("net.irisshaders.iris.texture.pbr.loader.PBRTextureLoaderRegistry", true, classLoader);
        Class<?> loaderClass = Class.forName("net.irisshaders.iris.texture.pbr.loader.PBRTextureLoader", true, classLoader);
        Class<?> consumerClass = Class.forName("net.irisshaders.iris.texture.pbr.loader.PBRTextureLoader$PBRTextureConsumer", true, classLoader);
        var normal = consumerClass.getMethod("acceptNormalTexture", AbstractTexture.class);
        var specular = consumerClass.getMethod("acceptSpecularTexture", AbstractTexture.class);
        Object loader = Proxy.newProxyInstance(loaderClass.getClassLoader(), new Class<?>[]{loaderClass},
                (proxy, method, args) -> {
                    if (method.getName().equals("load")) {
                        MaterialTexture texture = (MaterialTexture) args[0];
                        AbstractTexture normalMap = texture.map(true);
                        AbstractTexture specularMap = null;
                        try {
                            specularMap = texture.map(false);
                            normal.invoke(args[2], normalMap);
                            specular.invoke(args[2], specularMap);
                        } catch (Throwable exception) {
                            normalMap.close();
                            normalMap.releaseId();
                            if (specularMap != null) { specularMap.close(); specularMap.releaseId(); }
                            throw exception;
                        }
                        return null;
                    }
                    return switch (method.getName()) {
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        case "toString" -> "glTF material texture loader";
                        default -> null;
                    };
                });
        registryClass.getMethod("register", Class.class, loaderClass)
                .invoke(registryClass.getField("INSTANCE").get(null), MaterialTexture.class, loader);
    }

    private static final int[] LAYERS = {GltfMaterialExtensions.CLEARCOAT, GltfMaterialExtensions.CLEARCOAT_ROUGHNESS,
            GltfMaterialExtensions.TRANSMISSION, GltfMaterialExtensions.SPECULAR, GltfMaterialExtensions.SPECULAR_COLOR};

    static void warn(String message, Throwable exception) {
        if (WARNINGS.add(message)) LOGGER.warn(message + " | Support: " + ModMetadata.SUPPORT_URL, exception);
    }

    static void invalidate(ResourceLocation source) {
        RETRY.keySet().removeIf(key -> key.uses(source));
        var iterator = TEXTURES.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (!entry.getKey().uses(source)) continue;
            entry.getValue().release();
            iterator.remove();
        }
    }

    static void clear() {
        for (Entry entry : TEXTURES.values()) entry.release();
        TEXTURES.clear();
        RETRY.clear();
        WARNINGS.clear();
        GltfMaterialBaker.clear();
        budget = bytes = 0;
    }

    // RGB tint lives in the vertex color, except for glowing materials.
    record Key(GltfTextureInfo base, GltfTextureInfo metallic, GltfTextureInfo normal, GltfTextureInfo occlusion,
               GltfTextureInfo emissive, float metal, float roughness, float normalScale, float strength,
               float red, float green, float blue, float tintRed, float tintGreen, float tintBlue,
               float alpha, float cutoff, float coverage, GltfMaterialExtensions extensions,
               GltfClientConfig.ShaderMaterialFormat format) {
        boolean sameSources(Key other) {
            if (format != other.format || !Objects.equals(base, other.base) || !Objects.equals(metallic, other.metallic)
                    || !Objects.equals(normal, other.normal) || !Objects.equals(occlusion, other.occlusion)
                    || !Objects.equals(emissive, other.emissive)) return false;
            for (int slot : LAYERS)
                if (!Objects.equals(extensions.texture(slot), other.extensions.texture(slot))) return false;
            return true;
        }

        int changedMaps(Key old) {
            int dirty = 0;
            boolean glow = red != old.red || green != old.green || blue != old.blue
                    || extensions.emissiveStrength() != old.extensions.emissiveStrength();
            if (alpha != old.alpha || cutoff != old.cutoff || coverage != old.coverage || glow
                    || tintRed != old.tintRed || tintGreen != old.tintGreen || tintBlue != old.tintBlue) dirty |= 1;
            if (normalScale != old.normalScale || strength != old.strength) dirty |= 2;
            if (metal != old.metal || roughness != old.roughness || glow || extensions.ior() != old.extensions.ior() || !extensions.clearcoat().equals(old.extensions.clearcoat())
                    || !extensions.specular().equals(old.extensions.specular())) dirty |= 4;
            return dirty;
        }

        boolean uses(ResourceLocation id) {
            for (int slot : LAYERS) {
                GltfTextureInfo info = extensions.texture(slot);
                if (info != null && info.texture().equals(id)) return true;
            }
            return base != null && base.texture().equals(id) || metallic != null && metallic.texture().equals(id)
                    || normal != null && normal.texture().equals(id) || occlusion != null && occlusion.texture().equals(id)
                    || emissive != null && emissive.texture().equals(id);
        }

        Key(GltfMaterial m, GltfClientConfig.ShaderMaterialFormat format) {
            this(m.baseColorTexture(), m.metallicRoughnessTexture(), m.normalTexture(), m.occlusionTexture(),
                    m.emissiveTexture(), m.metallicFactor(), m.roughnessFactor(), m.normalScale(), m.occlusionStrength(),
                    m.emissiveRed(), m.emissiveGreen(), m.emissiveBlue(), m.glows() ? m.compatibleRed() : 1,
                    m.glows() ? m.compatibleGreen() : 1, m.glows() ? m.compatibleBlue() : 1,
                    m.alphaMode() == GltfMaterial.AlphaMode.MASK ? m.alpha() : 1,
                    m.alphaMode() == GltfMaterial.AlphaMode.MASK ? m.alphaCutoff() : 0, 1 - m.compatibleCoverage(1), m.extensions(), format);
        }
    }

    public static final class MaterialTexture extends AbstractTexture {
        private final GltfMaterialBaker.Sources sources;
        private final int[] ids = new int[3];

        MaterialTexture(GltfMaterialBaker.Sources sources, Key key) {
            this.sources = sources;
            try {
                ids[0] = getId();
                for (int i = 0; i < ids.length; i++) {
                    if (i > 0) ids[i] = TextureUtil.generateTextureId();
                    TextureUtil.prepareImage(ids[i], sources.width[i], sources.height[i]);
                }
                update(key, 7);
            } catch (RuntimeException | LinkageError error) {
                close();
                throw error;
            }
        }

        private void update(Key key, int dirty) {
            if (dirty != 0) GltfMaterialBaker.bake(sources, key, ids, dirty);
        }

        @Override
        public void load(ResourceManager resources) {
            // Generated and owned by the renderer.
        }

        @Override
        public void setFilter(boolean blur, boolean mipmap) {
            bind();
            sources.sampler.apply(true);
        }

        AbstractTexture map(boolean normal) {
            int slot = normal ? GltfMaterialBaker.NORMAL : GltfMaterialBaker.SPECULAR;
            // The shader mod may discard its holder independently when a shader pack changes.
            return new AbstractTexture() {
                @Override public int getId() { return ids[slot]; }
                @Override public void load(ResourceManager resources) { }
                @Override public void setFilter(boolean blur, boolean mipmap) {
                    bind();
                    sources.sampler.apply(true);
                }
            };
        }

        @Override
        public void close() {
            for (int i = 1; i < ids.length; i++) {
                if (ids[i] != 0) TextureUtil.releaseTextureId(ids[i]);
                ids[i] = 0;
            }
            releaseId();
            ids[0] = 0;
        }
    }
}
