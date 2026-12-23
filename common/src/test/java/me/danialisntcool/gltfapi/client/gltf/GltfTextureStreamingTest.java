package me.danialisntcool.gltfapi.client.gltf;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class GltfTextureStreamingTest {
    private static final GltfSampler MIP = GltfSampler.DEFAULT;
    private static final GltfSampler NEAREST = new GltfSampler(9728, 9728, 10497, 10497);

    @Test
    void countsNonSquareMipChainsAndExplicitNonMipSamplers() {
        var layout = GltfTextureLayout.rgba(17, 3);
        assertEquals(4 * (51 + 8 + 4 + 2 + 1), layout.bytes(0, MIP));
        assertEquals(4 * 51, layout.bytes(0, NEAREST));
        assertEquals(1, layout.dropFor(16));
        assertEquals(2, layout.dropFor(7));
        assertEquals(1, layout.height(2));
        assertEquals(4, layout.bytes(4, MIP));
        assertEquals(89_478_484L, GltfTextureLayout.rgba(4096, 4096).bytes(0, MIP));
    }

    @Test
    void compressedMipsIncludeWholeBlocksEvenAtOnePixel() {
        var layout = new GltfTextureLayout(13, 6, 4, 16, false);
        assertEquals(16 * (8 + 2 + 1 + 1), layout.bytes(0, MIP));
        assertEquals(32, layout.bytes(2, MIP));
        assertEquals(16, layout.bytes(3, MIP));
        var single = new GltfTextureLayout(512, 256, 1, 16, true);
        assertEquals(512 * 256, single.bytes(0, MIP));
        assertEquals(GltfTextureLayout.rgba(128, 64).bytes(0, MIP), single.bytes(2, MIP));
        var small = new GltfTextureLayout(16, 8, 1, 8, false);
        assertEquals(64, small.bytes(0, MIP));
    }

    @Test
    void honorsConfiguredLimitsAndExactDistanceBoundaries() {
        var settings = new GltfTextureStreaming.Settings(true, GltfTextureBudget.fixed(16 << 20), 1024, 1 << 20, 16, 1_000_000_000);
        assertEquals(128, settings.initialEdge(4));
        assertTrue(settings.initialEdge(10_000) < 128);
        var limited = new GltfTextureStreaming.Settings(true, GltfTextureBudget.fixed(16 << 20), 64, 1 << 20, 16, 1_000_000_000);
        assertEquals(64, limited.initialEdge(1));
        var disabled = new GltfTextureStreaming.Settings(false, GltfTextureBudget.fixed(16 << 20), 4096, 1 << 20, 16, 1_000_000_000);
        assertEquals(4096, disabled.initialEdge(10_000));
        try (var stream = new GltfTextureStreaming(settings, null, Runnable::run, (changed, sharper) -> {}, 0)) {
            assertEquals(0, stream.band(16 * 16));
            assertEquals(1, stream.band(16 * 16 + 1));
            assertEquals(1, stream.band(32 * 32));
            assertEquals(2, stream.band(32 * 32 + 1));
        }
    }

    @Test
    void sharingChecksContentAndDecodeOptionsEvenOnHashCollision() {
        var catalog = new GltfTextureCatalog();
        var first = ResourceLocation.fromNamespaceAndPath("test", "a");
        var second = ResourceLocation.fromNamespaceAndPath("test", "b");
        var a = new GltfImageData(new byte[]{0, 31}, false);
        var collision = new GltfImageData(new byte[]{1, 0}, false);
        assertEquals(a.hashCode(), collision.hashCode());
        var entry = catalog.intern(first, new GltfEmbeddedTexture(a, null, MIP, false));
        assertSame(entry, catalog.intern(second, new GltfEmbeddedTexture(new GltfImageData(a.bytes().clone(), false), null, MIP, false)));
        assertNotSame(entry, catalog.intern(second, new GltfEmbeddedTexture(collision, null, MIP, false)));
        assertNotSame(entry, catalog.intern(second, new GltfEmbeddedTexture(a, null, NEAREST, false)));
        assertNotSame(entry, catalog.intern(second, new GltfEmbeddedTexture(a, collision, MIP, false)));
        assertNotSame(entry, catalog.intern(second, new GltfEmbeddedTexture(new GltfImageData(a.bytes(), true), null, MIP, false)));
    }
}
