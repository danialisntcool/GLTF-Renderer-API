package me.danialisntcool.gltfapi.api.client;


/** Timing data shared by controllers. Keyframe indices address the sorted union of channel times. */
public final class GltfAnimationClip {
    private final float duration;
    private final float[] times;

    public GltfAnimationClip(float durationSeconds, float... keyframeTimes) {
        if (!Float.isFinite(durationSeconds) || durationSeconds < 0) {
            throw new IllegalArgumentException("Invalid clip duration");
        }
        duration = durationSeconds;
        times = keyframeTimes.clone();
        float previous = -1;
        for (float time : times) {
            if (!Float.isFinite(time) || time < 0 || time > duration || time <= previous) {
                throw new IllegalArgumentException("Expected ordered keyframes inside the clip");
            }
            previous = time;
        }
    }

    public float durationSeconds() {
        return duration;
    }

    public int keyframeCount() {
        return times.length;
    }

    public float keyframeTime(int index) {
        return times[index];
    }
}
