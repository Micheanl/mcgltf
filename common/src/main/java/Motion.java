package github.micheanl.mcgltf;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import net.minecraft.SharedConstants;
import org.joml.Vector3f;

public final class Motion<T> {
    public static final class Program<T> {
        private final Motion<T> motion;
        private final AnimationGraph<T> graph;
        private final Map<ModelLibrary.Actor, AnimationGraph<T>.Player> players;
        private final Targets targets;
        private final ToDoubleFunction<T> clock;

        public Program(Model model, JsonObject definition, Function<String, ToDoubleFunction<T>> inputs) {
            var channels = definition.has("bindings") ? definition.getAsJsonArray("bindings") : new JsonArray();
            motion = bind(model, channels, inputs);
            graph = definition.has("layers") ? AnimationGraph.bind(model, definition.getAsJsonArray("layers"), inputs) : null;
            players = graph == null ? Map.of() : new WeakHashMap<>();
            targets = definition.has("targets") ? new Targets(model, definition) : null;
            clock = targets == null ? null : inputs.apply("time");
        }

        public void animate(ModelLibrary.Actor actor, Scene.Subject subject, T state) {
            var pose = actor.pose();
            if (graph != null) {
                var player = players.computeIfAbsent(actor, key -> graph.player());
                player.sample(pose, state, Scene.hasListeners() ? event -> Scene.emit(subject, event) : null);
            }
            motion.apply(pose, state);
        }

        public boolean constrain(Scene.Subject subject, Pose pose, T state) {
            if (targets == null) return true;
            double time = clock == null ? 0 : clock.applyAsDouble(state) * SharedConstants.TICKS_PER_SECOND;
            return constrain(subject, pose, (float) (time - Math.floor(time)));
        }

        public boolean constrain(Scene.Subject subject, Pose pose, float partialTick) {
            return targets == null || targets.apply(subject, partialTick, pose);
        }
    }

    @FunctionalInterface
    private interface Output<T> {
        void write(Pose pose, T state, float value);
    }

    private record Binding<T>(ToDoubleFunction<T> input, float factor, float offset, float min, float max,
                              List<Output<T>> outputs) {
        void apply(Pose pose, T state) {
            double value = input.applyAsDouble(state) * factor + offset;
            if (!Double.isFinite(value)) throw new IllegalArgumentException("Non-finite motion input");
            float parameter = (float) Math.clamp(value, min, max);
            for (int i = 0; i < outputs.size(); i++) outputs.get(i).write(pose, state, parameter);
        }
    }

    private final Model model;
    private final List<Binding<T>> bindings;

    private Motion(Model model, List<Binding<T>> bindings) {
        this.model = model;
        this.bindings = List.copyOf(bindings);
    }

    public static <T> Motion<T> bind(Model model, JsonArray channels, Function<String, ToDoubleFunction<T>> inputs) {
        var bindings = new ArrayList<Binding<T>>();
        for (var element : channels) {
            var channel = element.getAsJsonObject();
            String key = required(channel, "input").getAsString();
            var input = inputs.apply(key);
            if (input == null) throw new IllegalArgumentException("Unknown motion input " + key);
            float factor = number(channel, "factor", 1);
            float offset = number(channel, "offset", 0);
            float low = number(channel, "min", -Float.MAX_VALUE);
            float high = number(channel, "max", Float.MAX_VALUE);
            if (low > high) throw new IllegalArgumentException("Invalid limits for " + key);
            var outputs = new ArrayList<Output<T>>();
            for (int node : nodes(model.rig(), channel)) outputs.add(output(model, node, channel, inputs));
            bindings.add(new Binding<>(input, factor, offset, low, high, List.copyOf(outputs)));
        }
        return new Motion<>(model, bindings);
    }

    public void apply(Pose pose, T state) {
        if (pose.model() != model) throw new IllegalArgumentException("Motion belongs to a different model");
        for (int i = 0; i < bindings.size(); i++) bindings.get(i).apply(pose, state);
    }

    private static List<Integer> nodes(Rig rig, JsonObject channel) {
        if (channel.has("role")) {
            String role = channel.get("role").getAsString();
            var matches = rig.nodes(role);
            if (matches.isEmpty()) throw new IllegalArgumentException("Unknown node role " + role);
            return matches;
        }
        if (!channel.has("node")) return List.of(-1);
        return List.of(Sockets.node(rig.model(), channel.get("node")));
    }

    private static <T> Output<T> output(Model model, int node, JsonObject channel,
                                        Function<String, ToDoubleFunction<T>> inputs) {
        String action = required(channel, "action").getAsString();
        if (action.equals("blend")) {
            String clockName = channel.has("clock") ? channel.get("clock").getAsString() : "time";
            var clock = inputs.apply(clockName);
            if (clock == null) throw new IllegalArgumentException("Unknown blend time source " + clockName);
            var points = new ArrayList<BlendTree.Point>();
            var names = model.animations().stream().map(Model.Animation::name).toList();
            for (var element : required(channel, "clips").getAsJsonArray()) {
                var point = element.getAsJsonObject();
                int clip = index(required(point, "clip"), names);
                float threshold = required(point, "threshold").getAsFloat();
                var playback = point.has("loop") && !point.get("loop").getAsBoolean()
                        ? Pose.Playback.ONCE : Pose.Playback.LOOP;
                points.add(new BlendTree.Point(threshold,
                        new AnimationTrack.Clip(clip, playback, number(point, "speed", 1))));
            }
            var tree = new BlendTree(model, points, node < 0 ? null : model.rig().subtree(node));
            return (pose, state, value) -> tree.sample(pose, value, clock.applyAsDouble(state));
        }
        if (action.equals("animation")) {
            int clip = index(required(channel, "clip"), model.animations().stream().map(Model.Animation::name).toList());
            var mask = node < 0 ? null : model.rig().subtree(node);
            var playback = channel.has("loop") && channel.get("loop").getAsBoolean()
                    ? Pose.Playback.LOOP : Pose.Playback.ONCE;
            float weight = number(channel, "weight", 1);
            if (weight < 0 || weight > 1) throw new IllegalArgumentException("Invalid animation weight");
            var blend = channel.has("additive") && channel.get("additive").getAsBoolean()
                    ? Pose.Blend.ADDITIVE : Pose.Blend.REPLACE;
            return (pose, state, seconds) -> pose.layer(clip, seconds, playback, weight, blend, mask);
        }
        if (action.equals("property")) {
            int material = index(required(channel, "material"), model.materials());
            var property = Pose.Property.valueOf(required(channel, "property").getAsString().toUpperCase(Locale.ROOT));
            return (pose, state, value) -> pose.property(material, property, Math.clamp(value, 0, 1));
        }
        if (action.equals("emission")) {
            int material = index(required(channel, "material"), model.materials());
            var color = vector(required(channel, "color"));
            if (color.x < 0 || color.y < 0 || color.z < 0
                    || color.x > 1 || color.y > 1 || color.z > 1) {
                throw new IllegalArgumentException("Expected a linear RGB color in [0, 1]");
            }
            return (pose, state, strength) -> pose.emission(material, color.x, color.y, color.z, Math.max(0, strength));
        }
        if (node < 0) throw new IllegalArgumentException("Missing node or role for " + action);
        return switch (action) {
            case "speech" -> {
                var timeline = new LipSync(model, node, channel);
                yield (pose, state, seconds) -> timeline.sample(pose, seconds);
            }
            case "aim", "reach" -> {
                int target = Sockets.node(model, required(channel, "target"));
                var offset = channel.has("offset_xyz") ? vector(channel.get("offset_xyz")) : new Vector3f();
                if (action.equals("aim")) {
                    var axis = vector(required(channel, "axis"));
                    yield (pose, state, weight) -> pose.aim(node, axis, target, offset, Math.clamp(weight, 0, 1));
                }
                model.rig().requireChain(node);
                var pole = vector(required(channel, "pole"));
                yield (pose, state, weight) -> pose.reach(node, target, offset, pole, Math.clamp(weight, 0, 1));
            }
            case "spring" -> {
                var tip = vector(required(channel, "tip"));
                float frequency = required(channel, "frequency").getAsFloat();
                float weight = number(channel, "weight", 1);
                float radius = number(channel, "radius", 0);
                var force = channel.has("acceleration") ? vector(channel.get("acceleration")) : null;
                var shapes = new ArrayList<Pose.Collider>();
                if (channel.has("colliders")) {
                    for (var element : channel.getAsJsonArray("colliders")) {
                        var collider = element.getAsJsonObject();
                        int parent = Sockets.node(model, required(collider, "node"));
                        var start = vector(required(collider, "center"));
                        var end = collider.has("end") ? vector(collider.get("end")) : start;
                        shapes.add(Pose.Collider.capsule(parent, start, end, required(collider, "radius").getAsFloat()));
                    }
                }
                var colliders = List.copyOf(shapes);
                yield (pose, state, seconds) -> pose.spring(node, tip, seconds, frequency, weight, radius, force, colliders);
            }
            case "rotate" -> {
                var axis = vector(required(channel, "axis"));
                if (!(axis.lengthSquared() > 0) || !Float.isFinite(axis.lengthSquared())) {
                    throw new IllegalArgumentException("Invalid rotation axis");
                }
                axis.normalize();
                yield (pose, state, degrees) -> pose.rotate(node, axis, (float) Math.toRadians(degrees));
            }
            case "translate" -> {
                var axis = vector(required(channel, "axis"));
                yield (pose, state, amount) -> pose.translate(node, amount * axis.x, amount * axis.y, amount * axis.z);
            }
            case "scale" -> (pose, state, value) -> pose.scaleBy(node, value, value, value);
            case "visible" -> {
                float threshold = number(channel, "threshold", 0.5f);
                yield (pose, state, value) -> pose.visible(node, value >= threshold);
            }
            case "weight" -> {
                int target = index(required(channel, "target"), model.nodes().get(node).morphTargets());
                yield (pose, state, value) -> pose.weight(node, target, value);
            }
            case "light" -> {
                int light = model.nodes().get(node).light();
                if (light < 0) throw new IllegalArgumentException("Node does not contain a light");
                yield (pose, state, strength) -> pose.intensity(light, Math.max(0, strength));
            }
            case "material" -> {
                if (model.nodes().get(node).mesh() < 0) throw new IllegalArgumentException("Expected a mesh node");
                int material = index(required(channel, "material"), model.materials());
                float threshold = number(channel, "threshold", 0.5f);
                yield (pose, state, value) -> {
                    if (value >= threshold) pose.material(node, material);
                };
            }
            default -> throw new IllegalArgumentException("Unknown motion action " + action);
        };
    }

    static int index(JsonElement key, List<String> names) {
        if (key.getAsJsonPrimitive().isNumber()) {
            int id = key.getAsInt();
            if (key.getAsDouble() != id) throw new IllegalArgumentException("Expected an integer index");
            return Objects.checkIndex(id, names.size());
        }
        String name = key.getAsString();
        int index = names.indexOf(name);
        if (index >= 0 && index == names.lastIndexOf(name)) return index;
        throw new IllegalArgumentException("Unknown or ambiguous name " + name);
    }

    static Vector3f vector(JsonElement value) {
        var items = value.getAsJsonArray();
        if (items.size() != 3) throw new IllegalArgumentException("Expected a three-component vector");
        var vector = new Vector3f(items.get(0).getAsFloat(), items.get(1).getAsFloat(), items.get(2).getAsFloat());
        if (!vector.isFinite()) throw new IllegalArgumentException("Expected a finite vector");
        return vector;
    }

    static JsonElement required(JsonObject object, String key) {
        var value = object.get(key);
        if (value == null || value.isJsonNull()) throw new IllegalArgumentException("Missing field " + key);
        return value;
    }

    static float number(JsonObject object, String key, float fallback) {
        if (!object.has(key)) return fallback;
        float value = object.get(key).getAsFloat();
        if (!Float.isFinite(value)) throw new IllegalArgumentException("Invalid number for " + key);
        return value;
    }
}
