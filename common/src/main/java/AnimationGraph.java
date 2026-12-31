package github.micheanl.mcgltf;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;

public final class AnimationGraph<T> {
    public record Event(String layer, String state, AnimationTrack.Marker marker) {}

    private record Transition<T>(int destination, ToDoubleFunction<T> channel, float min, float max,
                                 double after, double fade) {
        boolean matches(T input, double elapsed) {
            if (elapsed < after) return false;
            double value = channel.applyAsDouble(input);
            return value >= min && value <= max;
        }
    }

    private record State<T>(String name, AnimationTrack.Clip clip, List<AnimationTrack.Marker> markers,
                            List<Transition<T>> transitions) {}

    private record Layer<T>(String name, int priority, int initial, List<State<T>> states, Pose.Mask mask,
                            Pose.Blend blend, ToDoubleFunction<T> clock, ToDoubleFunction<T> weight) {}

    private final Model model;
    private final List<Layer<T>> layers;

    private AnimationGraph(Model model, List<Layer<T>> layers) {
        this.model = model;
        this.layers = List.copyOf(layers);
    }

    public static <T> AnimationGraph<T> bind(Model model, JsonArray definitions,
                                             Function<String, ToDoubleFunction<T>> inputs) {
        var clips = model.animations().stream().map(Model.Animation::name).toList();
        var layers = new ArrayList<Layer<T>>();
        var names = new HashSet<String>();
        for (var element : definitions) {
            var layer = element.getAsJsonObject();
            String name = Motion.required(layer, "name").getAsString();
            if (name.isBlank() || !names.add(name)) throw new IllegalArgumentException("Invalid layer " + name);
            var definitionsByName = Motion.required(layer, "states").getAsJsonObject();
            var keys = List.copyOf(definitionsByName.keySet());
            if (keys.isEmpty()) throw new IllegalArgumentException("Empty animation layer " + name);
            var states = new ArrayList<State<T>>();
            for (String key : keys) {
                var state = definitionsByName.getAsJsonObject(key);
                int index = Motion.index(Motion.required(state, "clip"), clips);
                var playback = state.has("playback")
                        ? Pose.Playback.valueOf(state.get("playback").getAsString().toUpperCase(Locale.ROOT))
                        : Pose.Playback.LOOP;
                var clip = new AnimationTrack.Clip(index, playback, Motion.number(state, "speed", 1));
                var markers = new ArrayList<AnimationTrack.Marker>();
                double duration = model.animations().get(index).durationSeconds();
                if (state.has("markers")) {
                    for (var item : state.getAsJsonArray("markers")) {
                        var event = item.getAsJsonObject();
                        var marker = new AnimationTrack.Marker(Motion.required(event, "seconds").getAsDouble(),
                                Motion.required(event, "name").getAsString());
                        if (marker.seconds() > duration) throw new IllegalArgumentException("Marker exceeds clip " + key);
                        markers.add(marker);
                    }
                }
                var transitions = new ArrayList<Transition<T>>();
                if (state.has("transitions")) {
                    for (var item : state.getAsJsonArray("transitions")) {
                        var edge = item.getAsJsonObject();
                        int to = Motion.index(Motion.required(edge, "to"), keys);
                        boolean conditional = edge.has("input");
                        ToDoubleFunction<T> input = conditional ? channel(inputs, edge.get("input").getAsString()) : value -> 1;
                        float min = Motion.number(edge, "min", edge.has("max") ? -Float.MAX_VALUE : 0.5f);
                        float max = Motion.number(edge, "max", Float.MAX_VALUE);
                        float fade = Motion.number(edge, "fade", 0);
                        double after = Motion.number(edge, "after", 0);
                        if (edge.has("on_end") && edge.get("on_end").getAsBoolean()) {
                            if (clip.speed() == 0) throw new IllegalArgumentException("A paused clip has no end");
                            after = Math.max(after, duration / Math.abs(clip.speed()));
                        }
                        if (min > max || fade < 0 || after < 0 || (!conditional && after == 0)) {
                            throw new IllegalArgumentException("Invalid transition from " + key);
                        }
                        transitions.add(new Transition<>(to, input, min, max, after, fade));
                    }
                }
                states.add(new State<>(key, clip, List.copyOf(markers), List.copyOf(transitions)));
            }
            int initial = layer.has("initial") ? Motion.index(layer.get("initial"), keys) : 0;
            int priority = layer.has("priority") ? layer.get("priority").getAsInt() : 0;
            var clock = channel(inputs, layer.has("clock") ? layer.get("clock").getAsString() : "time");
            float gain = Motion.number(layer, "weight", 1);
            var blend = layer.has("additive") && layer.get("additive").getAsBoolean() ? Pose.Blend.ADDITIVE : Pose.Blend.REPLACE;
            ToDoubleFunction<T> weight = value -> gain;
            if (layer.has("weight_input")) {
                var control = channel(inputs, layer.get("weight_input").getAsString());
                weight = value -> gain * control.applyAsDouble(value);
            }
            layers.add(new Layer<>(name, priority, initial, List.copyOf(states), mask(model, layer), blend, clock, weight));
        }
        layers.sort(Comparator.comparingInt(Layer::priority));
        return new AnimationGraph<>(model, layers);
    }

    private static Pose.Mask mask(Model model, JsonObject layer) {
        if (!layer.has("nodes")) return null;
        var values = layer.getAsJsonArray("nodes");
        int[] nodes = new int[values.size()];
        for (int i = 0; i < nodes.length; i++) nodes[i] = Sockets.node(model, values.get(i));
        return layer.has("descendants") && !layer.get("descendants").getAsBoolean()
                ? model.rig().mask(nodes) : model.rig().subtree(nodes);
    }

    private static <T> ToDoubleFunction<T> channel(Function<String, ToDoubleFunction<T>> inputs, String key) {
        var channel = inputs.apply(key);
        if (channel == null) throw new IllegalArgumentException("Unknown graph input " + key);
        return channel;
    }

    public Player player() { return new Player(); }

    public final class Player {
        private final List<Cursor> cursors = layers.stream().map(Cursor::new).toList();

        private Player() {}

        public void reset() {
            for (var cursor : cursors) {
                cursor.track.stop();
                cursor.current = cursor.layer.states.get(cursor.layer.initial);
                cursor.previous = Double.NaN;
            }
        }

        public void sample(Pose pose, T state, Consumer<Event> events) {
            if (pose.model() != model) throw new IllegalArgumentException("Unexpected graph model");
            Objects.requireNonNull(state);
            for (int i = 0; i < cursors.size(); i++) cursors.get(i).sample(pose, state, events);
        }

        public String state(String layer) {
            for (var cursor : cursors) {
                if (cursor.layer.name.equals(layer)) return cursor.current.name;
            }
            throw new IllegalArgumentException("Unknown animation layer " + layer);
        }
    }

    private final class Cursor {
        final Layer<T> layer;
        final AnimationTrack track;
        State<T> current;
        double entered;
        double previous = Double.NaN;

        Cursor(Layer<T> layer) {
            this.layer = layer;
            current = layer.states.get(layer.initial);
            track = new AnimationTrack(model, layer.mask);
        }

        void enter(int state, double seconds, double fade) {
            entered = seconds;
            current = layer.states.get(state);
            track.play(current.clip, seconds, fade);
            track.markers(current.markers);
        }

        void sample(Pose pose, T state, Consumer<Event> events) {
            double time = layer.clock.applyAsDouble(state);
            double weight = layer.weight.applyAsDouble(state);
            if (!Double.isFinite(time) || !Double.isFinite(weight)) throw new IllegalArgumentException("Invalid layer input");
            boolean enteredNow = Double.isNaN(previous);
            if (Double.isNaN(previous) || time < previous) {
                track.stop();
                enter(layer.initial, time, 0);
            }
            if (time != previous) {
                if (events == null || current.markers.isEmpty()) track.seek(time);
                else track.advance(time, marker -> events.accept(new Event(layer.name, current.name, marker)));
                for (var transition : current.transitions) {
                    if (transition.matches(state, time - entered)) {
                        enter(transition.destination, time, transition.fade);
                        enteredNow = time > previous || Double.isNaN(previous);
                        break;
                    }
                }
                previous = time;
                if (enteredNow && events != null && !current.markers.isEmpty()) {
                    double start = current.clip.speed() < 0 ? model.animations().get(current.clip.animation()).durationSeconds() : 0;
                    for (var marker : current.markers) {
                        if (marker.seconds() == start) events.accept(new Event(layer.name, current.name, marker));
                    }
                }
            }
            track.sample(pose, time, (float) Math.clamp(weight, 0, 1), layer.blend);
        }
    }
}
