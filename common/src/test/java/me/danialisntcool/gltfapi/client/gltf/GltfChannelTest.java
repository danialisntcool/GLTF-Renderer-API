package me.danialisntcool.gltfapi.client.gltf;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static me.danialisntcool.gltfapi.client.gltf.GltfChannel.Source.*;
import static org.junit.jupiter.api.Assertions.*;

class GltfChannelTest {
    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("test", path);
    }

    private static GltfTextureInfo texture(String path) {
        return new GltfTextureInfo(id(path), 0, 0, 0, 1, 1, 0, GltfSampler.DEFAULT);
    }

    private static GltfMaterial material(GltfTextureInfo map, float metallic, GltfMaterial.AlphaMode mode) {
        return new GltfMaterial(null, map, null, null, map, 0.5F, 1, 0.25F, 0.5F, metallic, 0.7F, 1, 1, 0, 0, 0, mode, 0.5F, false, false);
    }

    @Test
    void explainsWhereEachValueComesFrom() {
        var mapped = material(texture("orm"), 1, GltfMaterial.AlphaMode.BLEND);
        assertEquals(MAP, GltfChannel.METALLIC.read(mapped).source());
        assertEquals("0.7", GltfChannel.ROUGHNESS.read(mapped).value());
        assertEquals("0.5, 1, 0.25", GltfChannel.BASE_COLOR.read(mapped).value());
        assertEquals(FACTOR, GltfChannel.ALPHA.read(mapped).source());
        assertEquals(UNUSED_MAP, GltfChannel.EMISSIVE.read(mapped).source());
        assertEquals(MESH, GltfChannel.NORMAL.read(mapped).source());
        assertEquals(OFF, GltfChannel.OCCLUSION.read(mapped).source());
        var plain = material(null, 0, GltfMaterial.AlphaMode.OPAQUE);
        assertEquals(OFF, GltfChannel.METALLIC.read(plain).source());
        assertEquals(OFF, GltfChannel.ALPHA.read(plain).source());
        for (GltfChannel channel : GltfChannel.values()) assertNotNull(channel.read(plain).source(), channel.name());
        assertEquals(OFF, GltfChannel.CLEARCOAT_ROUGHNESS.read(plain).source());
        var coated = plain.withExtensions(GltfMaterialExtensions.NONE.withClearcoat(new GltfMaterialExtensions.Clearcoat(0.5F, 0.2F)));
        assertEquals("0.2", GltfChannel.CLEARCOAT_ROUGHNESS.read(coated).value());
        assertEquals(MESH, GltfChannel.CLEARCOAT_NORMAL.read(coated).source());
    }

    @Test
    void reloadedTexturesKeepNamesWithoutTouchingOtherModels() {
        GltfImageData first = new GltfImageData(new byte[]{1}, false), second = new GltfImageData(new byte[]{2}, false);
        var catalog = new GltfTextureCatalog(Map.of(new GltfTextureCatalog.Source(first, GltfSampler.DEFAULT, false), id("a/0")), Set.of(id("a/1")));
        assertEquals(id("a/0"), catalog.intern(id("a/5"), new GltfEmbeddedTexture(first, null, GltfSampler.DEFAULT, false)).location());
        assertEquals(Set.of(id("a/0")), catalog.reused());
        assertEquals(id("a/0/1"), catalog.intern(id("a/0"), new GltfEmbeddedTexture(second, null, GltfSampler.DEFAULT, false)).location());
        var third = new GltfImageData(new byte[]{3}, false);
        assertEquals(id("a/1/1"), catalog.intern(id("a/1"), new GltfEmbeddedTexture(third, null, GltfSampler.DEFAULT, false)).location());
        assertEquals(id("a/1/1"), catalog.intern(id("a/9"), new GltfEmbeddedTexture(third, null, GltfSampler.DEFAULT, false)).location());
    }
}