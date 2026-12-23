package me.danialisntcool.gltfapi.client.developer;

import me.danialisntcool.gltfapi.api.client.GltfAnimationClip;
import net.minecraft.Util;

// Owns its clock, so previews never touch gameplay controllers or their events.
final class Playback {
    static final float[] SPEEDS = {0.1F, 0.25F, 0.5F, 1, 2};
    String clip;
    boolean playing;
    boolean loop = true;
    int speed = 3;
    private float time;
    private long updated = Util.getMillis();

    void select(String name) {
        clip = name;
        time = 0;
        playing = name != null;
    }

    void toggle(GltfAnimationClip timing) {
        if (!playing && timing != null && time >= timing.durationSeconds()) time = 0;
        playing = !playing;
    }

    float update(GltfAnimationClip timing) {
        long now = Util.getMillis();
        float elapsed = Math.min(0.25F, (now - updated) / 1000F);
        updated = now;
        float duration = timing == null ? 0 : timing.durationSeconds();
        if (playing && duration > 0) {
            time += elapsed * SPEEDS[speed];
            if (time >= duration) {
                if (loop) {
                    time %= duration;
                } else {
                    time = duration;
                    playing = false;
                }
            }
        }
        return time = Math.min(time, duration);
    }

    void scrub(float seconds, GltfAnimationClip timing) {
        playing = false;
        time = Math.max(0, Math.min(timing.durationSeconds(), seconds));
    }

    // Moves to the next keyframe in the given direction.
    void step(int direction, GltfAnimationClip timing) {
        float target = direction > 0 ? timing.durationSeconds() : 0;
        for (int index = 0; index < timing.keyframeCount(); index++) {
            float key = timing.keyframeTime(index);
            if (direction > 0 && key > time + 1e-4F) {
                target = key;
                break;
            }
            if (direction < 0 && key < time - 1e-4F) target = key;
        }
        scrub(target, timing);
    }

    float time() {
        return time;
    }
}