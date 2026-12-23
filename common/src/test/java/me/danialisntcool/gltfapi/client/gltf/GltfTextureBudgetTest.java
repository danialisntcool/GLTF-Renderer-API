package me.danialisntcool.gltfapi.client.gltf;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static me.danialisntcool.gltfapi.client.gltf.GltfMemoryProbe.MIB;
import static org.junit.jupiter.api.Assertions.*;

final class GltfTextureBudgetTest {
    private static final long POLL = 2_000_000_000L;

    @Test
    void scalesDedicatedLimitWithTotalAndAvailableMemory() {
        for (int gib : new int[]{1, 2, 4, 8, 16, 24}) {
            long total = gib * 1024L * MIB;
            var probe = GltfMemoryProbe.dedicated(total, () -> total);
            assertEquals(Math.min(2048, gib * 128L) * MIB, probe.target(0));
        }
        assertEquals(32 * MIB, GltfMemoryProbe.dedicated(8192 * MIB, () -> 608 * MIB).target(0));
        assertEquals(0, GltfMemoryProbe.dedicated(8192 * MIB, () -> 0).target(0));
        assertEquals(8192 * MIB, GltfMemoryProbe.kib(8192 * 1024));
        assertEquals(GltfMemoryProbe.UNKNOWN, GltfMemoryProbe.kib(-1));
    }

    @Test
    void usesOnlyPartOfTheReportedTexturePoolAndCapsSharedGraphics() {
        assertEquals(256 * MIB, GltfMemoryProbe.texturePool(false, () -> 1664 * MIB).target(0));
        assertEquals(128 * MIB, GltfMemoryProbe.texturePool(true, () -> 1664 * MIB).target(0));
        assertEquals(32 * MIB, GltfMemoryProbe.systemMemory(4096 * MIB, () -> 4096 * MIB).target(0));
        assertEquals(0, GltfMemoryProbe.systemMemory(8192 * MIB, () -> 512 * MIB).target(0));
        assertEquals(128 * MIB, GltfMemoryProbe.systemMemory(32768 * MIB, () -> 8192 * MIB).target(0));
    }

    @Test
    void classifiesCommonSharedRenderersWithoutTreatingAllIntelAsShared() {
        for (String renderer : new String[]{"Intel(R) UHD Graphics", "Intel Iris Xe Graphics", "AMD Radeon(TM) Graphics",
                "AMD Radeon 780M", "Apple M2", "Mesa Intel(R) HD Graphics 620"}) {
            assertTrue(GltfMemoryProbe.likelyShared(renderer), renderer);
        }
        assertFalse(GltfMemoryProbe.likelyShared("Intel(R) Arc(TM) A770 Graphics"));
        assertFalse(GltfMemoryProbe.likelyShared("AMD Radeon RX 7900 XT"));
        assertFalse(GltfMemoryProbe.likelyShared(null));
    }

    @Test
    void doesNotMistakeOurOwnTexturesForExternalPressure() {
        var free = new AtomicLong(1280 * MIB);
        var source = GltfMemoryProbe.dedicated(8192 * MIB, free::get);
        long initial = source.target(0);
        free.addAndGet(-200 * MIB);
        assertEquals(initial, source.target(200 * MIB));
    }

    @Test
    void pollsInfrequentlyAndRecoversInStepsOnlyAfterConsistentReadings() {
        var calls = new AtomicInteger();
        var free = new AtomicLong(6000 * MIB);
        var source = GltfMemoryProbe.dedicated(8192 * MIB, () -> {
            calls.incrementAndGet();
            return free.get();
        });
        var budget = GltfTextureBudget.automatic(source, 0);
        assertEquals(1024 * MIB, budget.limit());
        free.set(0);
        for (int i = 1; i <= 119; i++) budget.update(i * 16_666_666L, 20 * MIB, 100 * MIB);
        assertEquals(1, calls.get());
        budget.update(POLL, 20 * MIB, 100 * MIB);
        assertEquals(20 * MIB, budget.limit());
        free.set(6000 * MIB);
        budget.update(POLL * 2, 20 * MIB, 20 * MIB);
        budget.update(POLL * 3, 20 * MIB, 20 * MIB);
        assertEquals(20 * MIB, budget.limit());
        free.set(0);
        budget.update(POLL * 4, 20 * MIB, 20 * MIB);
        free.set(6000 * MIB);
        budget.update(POLL * 5, 20 * MIB, 20 * MIB);
        budget.update(POLL * 6, 20 * MIB, 20 * MIB);
        assertEquals(20 * MIB, budget.limit());
        budget.update(POLL * 7, 20 * MIB, 20 * MIB);
        assertEquals(148 * MIB, budget.limit());
        assertEquals(8, calls.get());
    }

    @Test
    void toleratesSmallFluctuationsAndBadDriverReadings() {
        var free = new AtomicLong(2048 * MIB);
        var probe = GltfMemoryProbe.dedicated(8192 * MIB, free::get);
        var budget = GltfTextureBudget.automatic(probe, 0);
        free.set(2000 * MIB);
        budget.update(POLL, 0, 0);
        assertEquals(512 * MIB, budget.limit());
        free.set(9999 * MIB);
        budget.update(2 * POLL, 0, 0);
        assertEquals(512 * MIB, budget.limit());
        free.set(-1);
        budget.update(3 * POLL, 0, 0);
        budget.update(4 * POLL, 0, 0);
        assertEquals(128 * MIB, budget.limit());
        var broken = GltfMemoryProbe.texturePool(false, () -> { throw new IllegalStateException(); });
        assertEquals(128 * MIB, GltfTextureBudget.automatic(broken, 0).limit());
    }

    @Test
    void fixedAndUnavailableBudgetsStayPredictable() {
        var manual = GltfTextureBudget.fixed(771 * MIB);
        var shared = GltfTextureBudget.automatic(GltfMemoryProbe.fallback(true), 0);
        var unknown = GltfTextureBudget.automatic(GltfMemoryProbe.fallback(false), 0);
        for (var budget : new GltfTextureBudget[]{manual, shared, unknown}) {
            long expected = budget.limit();
            budget.update(10 * POLL, 0, 0);
            assertEquals(expected, budget.limit());
        }
        assertEquals(771 * MIB, manual.limit());
        assertEquals(64 * MIB, shared.limit());
        assertEquals(128 * MIB, unknown.limit());
    }
}
