package me.danialisntcool.gltfapi.api.client;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class GltfScreenLodTest {
    private static GltfModelHandle model(String name) {
        return GltfApi.model(ResourceLocation.fromNamespaceAndPath("test", name));
    }

    private static final List<GltfScreenLod.Level> LEVELS = List.of(new GltfScreenLod.Level(model("high"), 200),
            new GltfScreenLod.Level(model("mid"), 50), new GltfScreenLod.Level(model("low"), 0));

    @Test
    void hysteresisKeepsLevelsStableNearAThreshold() {
        var selector = new GltfScreenLod(LEVELS, 0.1, 0).selector();
        long frame = 0;
        for (double pixels : new double[]{210, 195, 205, 185, 199}) selector.update(pixels, ++frame, frame * 0.01);
        assertEquals(0, selector.level());
        selector.update(179, ++frame, frame * 0.01);
        assertEquals(1, selector.level());
        selector.update(215, ++frame, frame * 0.01);
        assertEquals(1, selector.level());
        selector.update(221, ++frame, frame * 0.01);
        assertEquals(0, selector.level());
        selector.update(1, ++frame, frame * 0.01);
        assertEquals(2, selector.level());
        selector.update(Double.POSITIVE_INFINITY, ++frame, frame * 0.01);
        assertEquals(0, selector.level());
    }

    @Test
    void transitionsAreBoundedAndAdvanceOncePerFrame() {
        var selector = new GltfScreenLod(LEVELS, 0, 0.25).selector();
        selector.update(300, 1, 1);
        assertEquals(0, selector.transition());
        assertNull(selector.previousModel());
        selector.update(100, 2, 1.02);
        assertEquals(model("high"), selector.previousModel());
        assertEquals(model("mid"), selector.model());
        float start = selector.transition();
        assertTrue(start > 0 && start < 0.01F);
        selector.update(5, 2, 9);
        assertEquals(1, selector.level());
        selector.update(100, 3, 1.145);
        assertEquals(0.5F, selector.transition(), 0.01F);
        selector.update(5, 4, 1.2);
        assertEquals(1, selector.level());
        selector.update(5, 5, 1.28);
        assertEquals(2, selector.level());
        assertEquals(model("mid"), selector.previousModel());
        selector.update(5, 6, 1.6);
        assertEquals(0, selector.transition());
    }

    @Test
    void aSmallMirrorNeverLowersTheMainView() {
        for (boolean mirrorFirst : new boolean[]{true, false}) {
            var selector = new GltfScreenLod(LEVELS, 0.1, 0).selector();
            for (int frame = 1; frame < 20; frame++) {
                selector.update(mirrorFirst ? 5 : 300, frame, frame * 0.01);
                selector.update(mirrorFirst ? 300 : 5, frame, frame * 0.01);
                if (frame > 1) assertEquals(0, selector.level(), "frame " + frame);
            }
            selector.update(5, 20, 0.2);
            selector.update(5, 21, 0.21);
            assertEquals(2, selector.level(), "One view alone decides again");
        }
    }

    @Test
    void returningAfterAPauseSnapsWithoutATransition() {
        var selector = new GltfScreenLod(LEVELS).selector();
        selector.update(300, 1, 1);
        selector.update(10, 2, 5);
        assertEquals(2, selector.level());
        assertEquals(0, selector.transition());
    }

    @Test
    void validatesLevels() {
        assertThrows(IllegalArgumentException.class, () -> new GltfScreenLod(List.of()));
        assertThrows(IllegalArgumentException.class, () -> new GltfScreenLod(List.of(LEVELS.get(1), LEVELS.get(0))));
        assertThrows(IllegalArgumentException.class, () -> new GltfScreenLod(LEVELS, 0.1, 5));
        assertThrows(IllegalArgumentException.class, () -> new GltfScreenLod.Level(model("a"), Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new GltfScreenLod(LEVELS).selector().update(Double.NaN, 1, 1));
    }
}
