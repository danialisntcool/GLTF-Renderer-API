package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.api.client.*;
import org.junit.jupiter.api.Test;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class GltfReloadFallbackTest {
    @Test
    void staleControllerUsesRestPose() {
        try (var model = GltfGpuAnimationSmoke.rig()) {
            var controller = new GltfAnimationController(Map.of("Old", new GltfAnimationClip(1, 0, 1)));
            controller.layer("base").state("walk", "Old", GltfAnimationController.Playback.LOOP).play("walk");
            var options = GltfRenderOptions.DEFAULT.withPose(controller.pose());
            var state = model.renderState(options);
            assertEquals(0, state.transforms()[256].m30());
            assertEquals(model.renderBounds(GltfRenderOptions.DEFAULT), model.renderBounds(options));
        }
    }

    @Test
    void controllerResumesAtSamePhaseWhenClipReturns() {
        var controller = new GltfAnimationController(Map.of("Run", new GltfAnimationClip(2)));
        var layer = controller.layer("base").state("run", "Run", GltfAnimationController.Playback.LOOP).play("run");
        controller.advance(0.5);
        controller.refreshClips(Map.of());
        controller.advance(3);
        assertEquals(0.5, layer.timeSeconds());
        controller.refreshClips(Map.of("Run", new GltfAnimationClip(4)));
        assertEquals(1, layer.timeSeconds());
        controller.advance(0.5);
        assertEquals(1.5, layer.timeSeconds());
    }

    @Test
    void unknownSceneClipAndVariantFallBackIndependently() {
        try (var model = GltfGpuAnimationSmoke.rig()) {
            var base = GltfRenderOptions.DEFAULT;
            assertAll(
                () -> assertSame(model.renderState(base).visibleNodes(), model.renderState(base.withScene("Old")).visibleNodes()),
                () -> assertEquals(0, model.renderState(base.withAnimation("Old", 1)).transforms()[256].m30()),
                () -> assertEquals(model.primitives(), model.primitives(base.withAppearance(GltfAppearance.DEFAULT.variant(3)))),
                () -> assertEquals(0.625f, model.renderState(base.withScene("Old").withAnimation("Move", 0.75f)).transforms()[256].m30()));
        }
    }
}
