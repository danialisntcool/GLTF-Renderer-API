package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.api.client.GltfAnimationClip;
import me.danialisntcool.gltfapi.api.client.GltfAnimationController;
import me.danialisntcool.gltfapi.api.client.GltfAnimationPose;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static me.danialisntcool.gltfapi.api.client.GltfAnimationController.Playback.*;
import static org.junit.jupiter.api.Assertions.*;

class GltfAnimationControllerTest {
    private final GltfAnimationController controller = new GltfAnimationController(Map.of(
            "walk", new GltfAnimationClip(1, 0, 0.25f, 0.75f, 1),
            "still", new GltfAnimationClip(0, 0)));
    private final List<String> events = new ArrayList<>();

    private float projected(double ahead) {
        return controller.pose(ahead).layers().get(0).samples().get(0).timeSeconds();
    }

    @Test
    void loopEmitsEveryCrossingInOrderWithoutRenderSideEffects() {
        var layer = controller.layer("base").state("move", "walk", LOOP)
                .onKeyframe("move", 3, () -> events.add("end"))
                .onEvent("move", 0, () -> events.add("start"))
                .onKeyframe("move", 1, () -> events.add("step")).play("move");
        var initial = controller.pose();
        assertSame(initial, controller.pose());
        assertEquals(0.25, projected(2.25));
        assertTrue(events.isEmpty());
        controller.advance(2.25);
        controller.advance(0);
        assertEquals(List.of("start", "step", "end", "start", "step", "end", "start", "step"), events);
        assertEquals(0.25, layer.timeSeconds());
        assertEquals(0, initial.layers().get(0).samples().get(0).timeSeconds());
        assertThrows(UnsupportedOperationException.class, () -> initial.layers().clear());
    }

    @Test
    void reverseOnceStartsAtEndAndHoldsFirstFrame() {
        var layer = controller.layer("base").state("back", "walk", ONCE, -2)
                .onKeyframe("back", 1, () -> events.add("early"))
                .onKeyframe("back", 2, () -> events.add("late"))
                .onComplete("back", () -> events.add("done")).play("back");
        assertEquals(1, projected(0));
        controller.advance(0.125);
        assertEquals(0.75, layer.timeSeconds());
        layer.paused(true);
        controller.advance(2);
        assertEquals(0.75, projected(1));
        layer.paused(false);
        controller.advance(1);
        controller.advance(1);
        assertTrue(layer.finished());
        assertEquals(0, projected(0.1));
        assertEquals(List.of("late", "early", "done"), events);
        layer.speed(1);
        controller.advance(0.5);
        assertEquals(0.5, projected(0));
    }

    @Test
    void pingPongTurnsDoNotDuplicateEndpoints() {
        var layer = controller.layer("events").state("go", "walk", PING_PONG)
                .onKeyframe("go", 0, () -> events.add("0"))
                .onKeyframe("go", 1, () -> events.add("1"))
                .onKeyframe("go", 3, () -> events.add("3")).play("go");
        var silent = controller.layer("silent").state("go", "walk", PING_PONG).play("go");
        for (double delta : new double[]{1, 0.75, 0, 0.25, 1.25}) {
            double preview = projected(delta);
            controller.advance(delta);
            assertEquals(preview, layer.timeSeconds());
            assertEquals(preview, silent.timeSeconds());
        }
        assertEquals(List.of("0", "1", "3", "1", "0", "1", "3"), events);
    }

    @Test
    void finishTransitionUsesRemainingTimeAndSkipsOutgoingEvents() {
        var layer = controller.layer("base")
                .state("action", "walk", ONCE, 2).state("idle", "walk", LOOP)
                .onComplete("action", () -> events.add("done"))
                .onFinish("action", "idle", 0.5)
                .onKeyframe("idle", 1, () -> events.add("step")).play("action");
        controller.advance(0.75);
        assertEquals("idle", layer.currentState());
        assertEquals(List.of("done", "step"), events);
        assertEquals(0.25, layer.timeSeconds());
        var samples = controller.pose().layers().get(0).samples();
        assertEquals(2, samples.size());
        assertEquals(1, samples.get(0).timeSeconds());
        assertEquals(0.5, samples.get(1).weight());
        layer.play("action", 1);
        controller.advance(0.25);
        assertEquals(3, controller.pose().layers().get(0).samples().size());
        layer.stop(0.25);
        controller.advance(0.25);
        assertSame(GltfAnimationPose.EMPTY, controller.pose());
    }

    @Test
    void guardsChooseFirstMatchAndDoNotRunDuringSampling() {
        boolean[] moving = {false};
        var layer = controller.layer("base")
                .state("idle", "still", LOOP).state("move", "walk", LOOP).state("fast", "walk", LOOP, 2)
                .transition("idle", "move", 0.2, () -> moving[0])
                .transition("idle", "fast", 0, () -> moving[0]).play("idle");
        controller.advance(0.1);
        moving[0] = true;
        controller.pose(0.25);
        assertEquals("idle", layer.currentState());
        controller.advance(0.1);
        assertEquals("move", layer.currentState());
        assertEquals(0.5, controller.pose().layers().get(0).samples().get(0).weight());
    }

    @Test
    void callbacksCanStartAnotherStateAndStaticClipCompletesOnce() {
        var layer = controller.layer("base").state("a", "still", ONCE).state("b", "walk", LOOP);
        layer.onEvent("a", 0, () -> events.add("begin")).onComplete("a", () -> {
            events.add("done");
            layer.play("b");
            assertThrows(IllegalStateException.class, () -> controller.advance(0));
        }).play("a");
        controller.advance(0);
        controller.advance(0.2);
        assertEquals(List.of("begin", "done"), events);
        assertEquals("b", layer.currentState());
        assertEquals(0.2, layer.timeSeconds());
    }

    @Test
    void fractionalTicksHitTheTerminalKeyOnTime() {
        var layer = controller.layer("base").state("once", "walk", ONCE)
                .onEvent("once", 1, () -> events.add("end")).play("once");
        for (int i = 0; i < 10; i++) controller.advance(0.1);
        assertTrue(layer.finished());
        assertEquals(List.of("end"), events);
    }

    @Test
    void fadeKeepsAdvancingWhenTheOneShotEndsBeforeIt() {
        var layer = controller.layer("base").state("idle", "still", LOOP).state("fast", "walk", ONCE, 4)
                .play("idle").play("fast", 1);
        var preview = controller.pose(0.5);
        controller.advance(0.5);
        assertTrue(layer.finished());
        assertEquals(preview, controller.pose());
        assertEquals(0.5f, controller.pose().layers().get(0).samples().get(1).weight());
        controller.advance(0.5);
        assertEquals(1, controller.pose().layers().get(0).samples().size());
        assertEquals(1, projected(0));
    }

    @Test
    void fractionalUpdatesKeepForwardAndReverseLoopCallbacksInSync() {
        for (double speed : new double[]{1, -1}) {
            var loop = new GltfAnimationController(Map.of("a", new GltfAnimationClip(0.3f, 0, 0.1f, 0.3f)));
            var track = loop.layer("body").state("x", "a", LOOP, speed)
                    .onKeyframe("x", 1, () -> events.add("step")).play("x");
            var other = loop.layer("silent").state("x", "a", LOOP, speed).play("x");
            events.clear();
            for (int i = 0; i < 60; i++) {
                loop.advance(0.05);
                assertEquals(other.timeSeconds(), track.timeSeconds());
            }
            assertEquals(10, events.size());
            assertEquals(speed > 0 ? 0 : 0.3f, track.timeSeconds(), 1e-6);
        }
    }

    @Test
    void zeroSpeedHoldsTheClipAndKeepsItsDirection() {
        for (double speed : new double[]{1, -1}) {
            var walk = new GltfAnimationController(Map.of("a", new GltfAnimationClip(1, 0, 1)));
            var track = walk.layer("body").state("walk", "a", LOOP, speed).play("walk");
            walk.advance(0.25);
            double held = track.timeSeconds();
            track.speed(0);
            walk.advance(5);
            assertEquals(held, track.timeSeconds());
            track.speed(speed);
            walk.advance(0.25);
            assertEquals(held + 0.25 * speed, track.timeSeconds(), 1e-6);
            track.speed(0).speed(-speed);
            walk.advance(0.25);
            assertEquals(held, track.timeSeconds(), 1e-6);
        }
        var once = new GltfAnimationController(Map.of("a", new GltfAnimationClip(1, 0, 1)));
        var track = once.layer("body").state("first", "a", ONCE).state("next", "a", LOOP).onFinish("first", "next", 0).play("first");
        track.speed(0);
        once.advance(10);
        assertEquals("first", track.currentState());
        track.speed(1);
        once.advance(1.5);
        assertEquals("next", track.currentState());
    }

    @Test
    void rejectsInvalidInputs() {
        var layer = controller.layer("base").state("loop", "walk", LOOP);
        assertThrows(IllegalArgumentException.class, () -> layer.state("broken", "bad", LOOP));
        assertThrows(IllegalArgumentException.class, () -> layer.state("x", "walk", LOOP, 0));
        assertThrows(IllegalArgumentException.class, () -> layer.play("loop", Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> layer.weight(Float.NaN));
        assertThrows(IllegalArgumentException.class, () -> layer.onFinish("loop", "loop", 0));
        assertThrows(IllegalArgumentException.class, () -> layer.onEvent("loop", 1.5, () -> {}));
        assertThrows(IllegalArgumentException.class, () -> controller.advance(-0.1));
        assertThrows(IllegalArgumentException.class, () -> controller.pose(Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> new GltfAnimationClip(1, 0.5f, 0.2f));
    }

    // 0.7F is a little less than 0.7 and 1.2F a little more than 1.2.
    @Test
    void markersAtTheEndOfAClipFireForEveryDuration() {
        for (float duration : new float[]{0.7F, 1.2F}) {
            double marker = duration == 0.7F ? 0.7 : 1.2;
            var forwards = new GltfAnimationController(Map.of("clip", new GltfAnimationClip(duration, 0, duration)));
            forwards.layer("base").state("s", "clip", ONCE).onEvent("s", marker, () -> events.add("forwards")).play("s");
            forwards.advance(2);
            var backwards = new GltfAnimationController(Map.of("clip", new GltfAnimationClip(duration, 0, duration)));
            backwards.layer("base").state("s", "clip", ONCE, -1).onEvent("s", marker, () -> events.add("backwards")).play("s");
            backwards.advance(2);
            assertEquals(List.of("forwards", "backwards"), events, "Clip of " + duration + " seconds");
            events.clear();
        }
    }

    @Test
    void keyframeMarkersFollowAReloadedClip() {
        controller.layer("base").state("move", "walk", LOOP).onKeyframe("move", 2, () -> events.add("step")).onEvent("move", 0.5, () -> events.add("fixed")).play("move");
        controller.refreshClips(Map.of("walk", new GltfAnimationClip(1, 0, 0.1F, 0.2F, 1)));
        controller.advance(0.3);
        assertEquals(List.of("step"), events);
        controller.refreshClips(Map.of("walk", new GltfAnimationClip(1, 0, 1)));
        controller.advance(0.9);
        assertEquals(List.of("step", "fixed"), events);
        controller.refreshClips(Map.of("walk", new GltfAnimationClip(1, 0, 0.1F, 0.6F, 1)));
        controller.advance(0.9);
        assertEquals(List.of("step", "fixed", "fixed", "step"), events);
    }
}
