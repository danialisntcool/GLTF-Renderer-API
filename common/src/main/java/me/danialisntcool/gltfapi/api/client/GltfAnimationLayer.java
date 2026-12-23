package me.danialisntcool.gltfapi.api.client;

import me.danialisntcool.gltfapi.api.client.GltfAnimationController.Playback;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;

import static me.danialisntcool.gltfapi.api.client.GltfAnimationController.checkSeconds;

/** Independent playback and state machine for one layer. Negative speed starts at the final key. */
public final class GltfAnimationLayer {
    // The key index is -1 for markers with a fixed time.
    private record Event(int key, float time, Runnable callback) {
        static final Comparator<Event> ORDER = Comparator.comparingDouble(Event::time);

        // A key that the clip no longer has never fires.
        Event retimed(GltfAnimationClip clip) {
            return key < 0 ? this : new Event(key, key < clip.keyframeCount() ? clip.keyframeTime(key) : Float.NaN, callback);
        }
    }
    private record Transition(State to, double fade, BooleanSupplier guard) {}

    private static final class State {
        final String name;
        final String clip;
        GltfAnimationClip timing;
        boolean missing;
        final Playback mode;
        final double speed;
        final List<Event> events = new ArrayList<>();
        final List<Transition> transitions = new ArrayList<>();
        Transition finish;
        Runnable completion;

        State(String name, String clip, GltfAnimationClip timing, Playback mode, double speed) {
            this.name = name;
            this.clip = clip;
            this.timing = timing;
            this.mode = mode;
            this.speed = speed;
        }
    }

    private Map<String, GltfAnimationClip> clips;
    private final Map<String, State> states = new HashMap<>();
    private final Runnable invalidate;
    private final ArrayList<Track> outgoing = new ArrayList<>();
    private Track current;
    private double fadeTime;
    private double fadeDuration;
    private float weight = 1;
    private boolean paused;
    private GltfAnimationMask mask = GltfAnimationMask.ALL;

    GltfAnimationLayer(Map<String, GltfAnimationClip> clips, Runnable invalidate) {
        this.clips = clips;
        this.invalidate = invalidate;
    }

    void refreshClips(Map<String, GltfAnimationClip> replacements) {
        clips = replacements;
        for (State state : states.values()) {
            GltfAnimationClip next = clips.get(state.clip);
            state.missing = next == null;
            if (next == null) continue;
            state.timing = next;
            state.events.replaceAll(event -> event.retimed(next));
            state.events.sort(Event.ORDER);
        }
        if (current != null) current.refreshDuration();
        for (Track track : outgoing) track.refreshDuration();
    }

    public GltfAnimationLayer state(String name, String clip, Playback mode) {
        return state(name, clip, mode, 1);
    }

    public GltfAnimationLayer state(String name, String clip, Playback mode, double speed) {
        Objects.requireNonNull(name);
        Objects.requireNonNull(mode);
        checkSpeed(speed);
        if (speed == 0) throw new IllegalArgumentException("A state needs a nonzero speed. Use speed(0) or paused(true) to hold it");
        GltfAnimationClip timing = clips.get(clip);
        if (timing == null) throw new IllegalArgumentException("Unknown animation " + clip);
        State state = new State(name, clip, timing, mode, speed);
        if (states.putIfAbsent(name, state) != null) throw new IllegalArgumentException("Duplicate state " + name);
        return this;
    }

    private State require(String name) {
        State state = states.get(name);
        if (state == null) throw new IllegalArgumentException("Unknown state " + name);
        return state;
    }

    /** The first matching transition wins. Guards should only read gameplay state. */
    public GltfAnimationLayer transition(String from, String to, double fadeSeconds, BooleanSupplier guard) {
        checkSeconds(fadeSeconds);
        require(from).transitions.add(new Transition(require(to), fadeSeconds, Objects.requireNonNull(guard)));
        return this;
    }

    public GltfAnimationLayer onFinish(String from, String to, double fadeSeconds) {
        checkSeconds(fadeSeconds);
        State state = oneShot(from);
        state.finish = new Transition(require(to), fadeSeconds, null);
        return this;
    }

    public GltfAnimationLayer onComplete(String name, Runnable callback) {
        oneShot(name).completion = Objects.requireNonNull(callback);
        return this;
    }

    private State oneShot(String name) {
        State state = require(name);
        if (state.mode != Playback.ONCE) throw new IllegalArgumentException("Only ONCE states can finish");
        return state;
    }

    public GltfAnimationLayer onKeyframe(String name, int index, Runnable callback) {
        return on(require(name), index, require(name).timing.keyframeTime(index), callback);
    }

    /** A marker on the clip timeline. Outgoing tracks remain visual only during a crossfade. */
    public GltfAnimationLayer onEvent(String name, double seconds, Runnable callback) {
        checkSeconds(seconds);
        State state = require(name);
        // Clip times are floats, so 0.7 seconds has to match a clip that lasts 0.7F.
        float time = (float) seconds;
        if (time > state.timing.durationSeconds()) throw new IllegalArgumentException("Marker past clip duration");
        return on(state, -1, time, callback);
    }

    private GltfAnimationLayer on(State state, int key, float time, Runnable callback) {
        state.events.add(new Event(key, time, Objects.requireNonNull(callback)));
        state.events.sort(Event.ORDER);
        return this;
    }

    public GltfAnimationLayer play(String name) {
        return play(name, 0);
    }

    /** Explicit play restarts the destination, even if it is already active. */
    public GltfAnimationLayer play(String name, double fadeSeconds) {
        change(require(name), fadeSeconds);
        return this;
    }

    public GltfAnimationLayer stop(double fadeSeconds) {
        change(null, fadeSeconds);
        return this;
    }

    private void change(State next, double fadeSeconds) {
        checkSeconds(fadeSeconds);
        if (fadeSeconds == 0) {
            outgoing.clear();
        } else {
            float mix = mix(0);
            // Preserve the current blend if another transition interrupts this one.
            for (int i = outgoing.size() - 1; i >= 0; i--) {
                Track track = outgoing.get(i);
                track.weight *= 1 - mix;
                if (track.weight < 0.000001f) outgoing.remove(i);
            }
            if (current != null && mix > 0) {
                current.weight = mix;
                outgoing.add(current);
            }
        }
        current = next == null ? null : new Track(next);
        fadeTime = 0;
        fadeDuration = fadeSeconds;
        invalidate.run();
    }

    private float mix(double ahead) {
        if (fadeTime + ahead >= fadeDuration) return 1;
        double t = (fadeTime + ahead) / fadeDuration;
        return (float) (t * t * (3 - 2 * t));
    }

    public GltfAnimationLayer weight(float weight) {
        if (!(weight >= 0 && weight <= 1)) throw new IllegalArgumentException("Weight must be in [0, 1]");
        this.weight = weight;
        invalidate.run();
        return this;
    }

    public GltfAnimationLayer mask(GltfAnimationMask mask) {
        this.mask = Objects.requireNonNull(mask);
        invalidate.run();
        return this;
    }

    public GltfAnimationLayer paused(boolean value) {
        paused = value;
        invalidate.run();
        return this;
    }

    private static void checkSpeed(double speed) {
        if (!Double.isFinite(speed)) throw new IllegalArgumentException("Use a finite speed");
    }

    // Zero holds the current time and keeps the direction.
    public GltfAnimationLayer speed(double speed) {
        checkSpeed(speed);
        if (current == null) throw new IllegalStateException("No active state");
        if (speed != 0 && current.backwards != speed < 0) {
            current.backwards = speed < 0;
            current.reverse = !current.reverse;
            current.finished = false;
        }
        current.speed = speed;
        invalidate.run();
        return this;
    }

    public String currentState() {
        return current == null ? null : current.state.name;
    }

    public double timeSeconds() {
        return current == null ? 0 : current.time;
    }

    public boolean finished() {
        return current != null && current.finished;
    }

    GltfAnimationPose.Layer sample(double ahead) {
        if (weight == 0 || (current == null && outgoing.isEmpty())) return null;
        if (paused) ahead = 0;
        float mix = mix(ahead);
        if (outgoing.isEmpty() || mix == 1) {
            if (current == null || mix == 0) return null;
            return new GltfAnimationPose.Layer(mask, List.of(current.sample(ahead, weight * mix)));
        }
        List<GltfAnimationPose.Sample> samples = new ArrayList<>(outgoing.size() + 1);
        for (Track track : outgoing) samples.add(track.sample(ahead, weight * track.weight * (1 - mix)));
        if (current != null && mix > 0) samples.add(current.sample(ahead, weight * mix));
        return new GltfAnimationPose.Layer(mask, samples);
    }

    void advance(double seconds, List<Runnable> pending) {
        if (paused) return;
        if (current != null) {
            for (Transition transition : current.state.transitions) {
                if (transition.guard.getAsBoolean()) {
                    change(transition.to, transition.fade);
                    break;
                }
            }
        }
        if (current == null && outgoing.isEmpty()) return;
        if (seconds > 0 && (!outgoing.isEmpty() || fadeTime < fadeDuration || current != null && !current.finished)) {
            invalidate.run();
        }
        for (int changes = 0; ; changes++) {
            if (changes > 1024) throw new IllegalStateException("Runaway animation completion transitions");
            double step = seconds;
            if (current != null && current.state.finish != null && !current.finished && current.speed != 0) {
                step = Math.min(step, current.remaining() / Math.abs(current.speed));
            }
            fadeTime += step;
            if (fadeTime >= fadeDuration) {
                outgoing.clear();
            } else {
                for (Track track : outgoing) track.advance(step, null);
            }
            if (current == null || current.finished || current.state.missing) return;
            current.advance(step, pending);
            if (!current.finished) return;
            State state = current.state;
            if (state.completion != null) pending.add(state.completion);
            if (state.finish == null) return;
            change(state.finish.to, state.finish.fade);
            seconds -= step;
        }
    }

    private static final class Track {
        final State state;
        double duration;
        double time;
        double speed;
        boolean reverse;
        boolean backwards;
        boolean started;
        boolean finished;
        float weight = 1;

        Track(State state) {
            this.state = state;
            duration = state.timing.durationSeconds();
            speed = state.speed;
            reverse = backwards = speed < 0;
            time = reverse ? duration : 0;
        }

        void refreshDuration() {
            double next = state.timing.durationSeconds();
            if (next == duration) return;
            time = duration == 0 ? (reverse ? next : 0) : time / duration * next;
            duration = next;
        }

        double remaining() {
            return reverse ? time : duration - time;
        }

        GltfAnimationPose.Sample sample(double ahead, float weight) {
            float projected = (float) position(ahead, false);
            return new GltfAnimationPose.Sample(state.clip, projected, weight, projected == duration);
        }

        private double offset(double seconds) {
            double distance = seconds * Math.abs(speed);
            if (!Double.isFinite(distance)) throw new IllegalArgumentException("Animation time overflow");
            double value = (reverse ? duration - time : time) + distance;
            if (distance == 0 || value < duration * 0.5) return value;
            // Snap at the precision of the glTF float keys, including after many fractional ticks.
            double boundary = Math.rint(value / duration) * duration;
            return Math.abs(value - boundary) <= 0.5 * Math.ulp((float) duration) ? boundary : value;
        }

        private double position(double seconds, boolean commit) {
            if (duration == 0 || seconds == 0 || finished) return time;
            double value = offset(seconds);
            boolean backwards = reverse;
            if (state.mode == Playback.ONCE) {
                value = Math.min(value, duration);
            } else {
                double turns = Math.floor(value / duration);
                if (state.mode == Playback.PING_PONG && turns % 2 == 1) backwards = !backwards;
                value -= turns * duration;
                value = Math.max(0, Math.min(value, duration));
            }
            if (commit) reverse = backwards;
            return backwards ? duration - value : value;
        }

        void advance(double seconds, List<Runnable> pending) {
            boolean events = pending != null && !state.events.isEmpty();
            if (!started) {
                if (events) atStart(pending);
                started = true;
            }
            if (finished) return;
            if (state.mode == Playback.ONCE) {
                boolean end = remaining() == 0 || seconds > 0 && offset(seconds) >= duration;
                double next = end ? (reverse ? 0 : duration) : position(seconds, false);
                if (events) crossed(next, pending);
                time = next;
                finished = end;
                return;
            }
            if (duration == 0 || seconds == 0) return;
            if (!events) {
                time = position(seconds, true);
                return;
            }
            double turns = Math.floor(offset(seconds) / duration);
            if (turns > 65536) throw new IllegalArgumentException("Too many animation events in one update");
            double next = position(seconds, false);
            for (int i = 0; i < turns; i++) {
                double end = reverse ? 0 : duration;
                crossed(end, pending);
                if (state.mode == Playback.PING_PONG) {
                    time = end;
                    reverse = !reverse;
                } else {
                    time = reverse ? duration : 0;
                    atStart(pending);
                }
            }
            crossed(next, pending);
            time = next;
        }

        private void atStart(List<Runnable> pending) {
            for (Event event : state.events) if (event.time == (float) time) pending.add(event.callback);
        }

        private void crossed(double next, List<Runnable> pending) {
            if (reverse) {
                for (int i = state.events.size() - 1; i >= 0; i--) {
                    Event event = state.events.get(i);
                    if (event.time < (float) time && event.time >= (float) next) pending.add(event.callback);
                }
            } else {
                for (Event event : state.events) {
                    if (event.time > (float) time && event.time <= (float) next) pending.add(event.callback);
                }
            }
        }
    }
}
