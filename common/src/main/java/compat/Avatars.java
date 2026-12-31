package github.micheanl.mcgltf.compat;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import github.micheanl.mcgltf.Appearances;
import github.micheanl.mcgltf.Attachment;
import github.micheanl.mcgltf.Integrations;
import github.micheanl.mcgltf.Model;
import github.micheanl.mcgltf.Pose;
import github.micheanl.mcgltf.PoseSnapshot;
import github.micheanl.mcgltf.RenderContext;
import github.micheanl.mcgltf.Scene;
import github.micheanl.mcgltf.Socket;
import github.micheanl.mcgltf.Speech;
import github.micheanl.mcgltf.WorldSpace;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import org.joml.Matrix4f;

public final class Avatars {
    public enum View {
        BODY("body"), FIRST_PERSON("first_person"), LEFT_ARM("left_arm"), RIGHT_ARM("right_arm");

        private final String key;

        View(String key) {
            this.key = key;
        }
    }

    public record Bone(String name, float x, float y, float z) {}

    @FunctionalInterface
    public interface Input {
        double sample(Player player, View view, float partialTick);
    }

    private record Joint(Bone rest, int offset) {}
    private record Link(Joint source, int node) {}
    private record Mount(EquipmentSlot slot, int node) {}
    private static final class Rig {
        final WeakReference<List<?>> source;
        final Map<String, Joint> joints;

        Rig(List<?> skeleton, Map<String, Joint> joints) {
            source = new WeakReference<>(skeleton);
            this.joints = joints;
        }
    }

    private static final int STRIDE = 12;
    private static final int HIDE_MESH = 9;
    private static final int PIVOT_REQUESTED = 11;
    private static final float MODEL_UNITS = 16;
    private static final Map<Object, Rig> RIGS = new WeakHashMap<>();
    private static final Map<String, String> PROFILES = new HashMap<>();
    private static final Map<Player, String> SELECTIONS = new WeakHashMap<>();
    private static final Appearances<State> MODELS = new Appearances<>("players", Avatars::input, Mapping::new);
    private static final Appearances<State> EQUIPMENT = new Appearances<>("equipment", Avatars::input);

    private Avatars() {}

    public static Scene.Subscription inputs(String domain, Function<String, Input> resolve) {
        return Scene.inputs(domain, name -> {
            var input = resolve.apply(name);
            if (input == null) return null;
            return (entity, view, tick) -> {
                if (!(entity instanceof Player player)) return 0;
                var selected = switch (view) {
                    case "first_person" -> View.FIRST_PERSON;
                    case "left_arm" -> View.LEFT_ARM;
                    case "right_arm" -> View.RIGHT_ARM;
                    default -> View.BODY;
                };
                return input.sample(player, selected, tick);
            };
        });
    }

    public static View arm(HumanoidArm arm) {
        return arm == HumanoidArm.LEFT ? View.LEFT_ARM : View.RIGHT_ARM;
    }

    public static void register(String source, String id) {
        if (source.isBlank() || id.isBlank()) throw new IllegalArgumentException("Expected a source and avatar identifier");
        PROFILES.put(source, id);
    }

    public static void unregister(String source) {
        PROFILES.remove(source);
    }

    public static void select(Player player, String id) {
        if (id.isBlank()) throw new IllegalArgumentException("Missing avatar identifier");
        SELECTIONS.put(player, id);
    }

    public static void reset(Player player) {
        SELECTIONS.remove(player);
    }

    public static Optional<PoseSnapshot> snapshot(Player player, View view) {
        return MODELS.snapshot(player, view.key);
    }

    public static Optional<Socket> find(Player player, View view, String name) {
        return MODELS.socket(player, view.key, name);
    }

    public static Attachment.Anchor socket(Player player, View view, String name) {
        return poses -> {
            var socket = find(player, view, name).orElse(null);
            return socket != null && socket.apply(poses);
        };
    }

    private static final class State {
        final Player player;
        final View view;
        final Rig rig;
        FloatBuffer channels;
        final float partialTick;
        List<Mount> mounts = List.of();

        State(Player player, View view, Rig rig, FloatBuffer channels, float partialTick) {
            this.player = player;
            this.view = view;
            this.rig = rig;
            this.channels = channels;
            this.partialTick = partialTick;
        }

        double voice(Speech.Channel channel) {
            if (!Integrations.voiceChat()) return 0;
            return VoiceChat.level(player == Minecraft.getInstance().player ? null : player.getUUID(), channel);
        }
    }

    private static ToDoubleFunction<State> input(String key) {
        return switch (key) {
            case "time" -> state -> (state.player.tickCount + (double) state.partialTick) / SharedConstants.TICKS_PER_SECOND;
            case "swing" -> state -> state.player.getAttackAnim(state.partialTick);
            case "crouching" -> state -> state.player.isCrouching() ? 1 : 0;
            case "sprinting" -> state -> state.player.isSprinting() ? 1 : 0;
            case "swimming" -> state -> state.player.isSwimming() ? 1 : 0;
            case "riding" -> state -> state.player.isPassenger() ? 1 : 0;
            case "seat" -> state -> Scene.seat(state.player);
            case "driver" -> state -> Scene.driver(state.player) ? 1 : 0;
            case "speed" -> state -> state.player.getDeltaMovement().horizontalDistance();
            case "head_yaw" -> state -> state.player.getYHeadRot() - state.player.yBodyRot;
            case "head_pitch" -> state -> state.player.getXRot();
            case "hurt" -> state -> state.player.hurtTime;
            case "health" -> state -> state.player.getHealth() / Math.max(1, state.player.getMaxHealth());
            case "grounded" -> state -> state.player.onGround() ? 1 : 0;
            case "using" -> state -> state.player.isUsingItem() ? 1 : 0;
            case "use_time" -> state -> state.player.getTicksUsingItem() / (double) SharedConstants.TICKS_PER_SECOND;
            case "first_person" -> state -> state.view == View.BODY ? 0 : 1;
            case "left_hand" -> state -> state.view == View.LEFT_ARM ? 1 : 0;
            case "voice" -> state -> state.voice(Speech.Channel.LEVEL);
            default -> {
                if (key.startsWith("voice.")) {
                    var channel = Speech.Channel.valueOf(key.substring("voice.".length()).toUpperCase(Locale.ROOT));
                    yield state -> state.voice(channel);
                }
                if (key.startsWith("equipment.")) {
                    var slot = slot(key.substring("equipment.".length()));
                    yield state -> state.player.getItemBySlot(slot).isEmpty() ? 0 : 1;
                }
                var input = Scene.signal(key);
                yield input == null ? null : state -> input.read(state.player, state.view.key, state.partialTick);
            }
        };
    }

    private static EquipmentSlot slot(String name) {
        for (var slot : EquipmentSlot.values()) {
            if (slot.getName().equals(name)) return slot;
        }
        throw new IllegalArgumentException("Unknown equipment slot " + name);
    }

    private static int node(Model model, JsonElement value) {
        if (value.getAsJsonPrimitive().isNumber()) {
            int index = value.getAsInt();
            if (value.getAsDouble() != index || index < 0 || index >= model.nodes().size()) {
                throw new IllegalArgumentException("Invalid avatar node");
            }
            return index;
        }
        return model.rig().node(value.getAsString());
    }

    private static final class Mapping implements Appearances.Animator<State> {
        private final Model model;
        private final Map<String, Integer> mappings = new HashMap<>();
        private final Map<Rig, List<Link>> links = new WeakHashMap<>();
        private final List<Mount> mounts = new ArrayList<>();
        private final float unit;

        Mapping(Model model, JsonObject description) {
            this.model = model;
            if (description.has("bones")) {
                for (var entry : description.getAsJsonObject("bones").entrySet()) {
                    mappings.put(entry.getKey(), node(model, entry.getValue()));
                }
                if (mappings.values().stream().distinct().count() != mappings.size()) {
                    throw new IllegalArgumentException("Multiple avatar bones drive the same node");
                }
            }
            if (description.has("equipment")) {
                for (var entry : description.getAsJsonObject("equipment").entrySet()) {
                    mounts.add(new Mount(slot(entry.getKey()), node(model, entry.getValue())));
                }
            }
            float units = description.has("units_per_block") ? description.get("units_per_block").getAsFloat() : MODEL_UNITS;
            if (!(units > 0) || !Float.isFinite(units) || !Float.isFinite(1 / units)) {
                throw new IllegalArgumentException("Invalid avatar unit scale");
            }
            unit = 1 / units;
        }

        private List<Link> resolve(Rig source) {
            var result = new ArrayList<Link>();
            if (mappings.isEmpty()) {
                source.joints.forEach((name, joint) -> {
                    var matches = model.rig().nodes(name);
                    if (matches.isEmpty()) {
                        int node = model.rig().find(name).orElse(-1);
                        if (node >= 0) result.add(new Link(joint, node));
                    } else {
                        for (int node : matches) result.add(new Link(joint, node));
                    }
                });
            } else {
                for (var mapping : mappings.entrySet()) {
                    var joint = source.joints.get(mapping.getKey());
                    if (joint == null) return List.of();
                    result.add(new Link(joint, mapping.getValue()));
                }
            }
            return List.copyOf(result);
        }

        @Override
        public boolean apply(State state, Pose pose) {
            var active = links.computeIfAbsent(state.rig, this::resolve);
            if (active.isEmpty()) return false;
            for (int i = 0; i < active.size(); i++) {
                var link = active.get(i);
                var source = link.source;
                var rest = source.rest;
                int offset = source.offset;
                for (int v = 0; v < 9; v++) {
                    if (!Float.isFinite(state.channels.get(offset + v))) return false;
                }
                pose.joint(link.node, rest.x, rest.y, rest.z, state.channels, offset, -unit, unit, unit);
            }
            state.mounts = mounts;
            return true;
        }
    }

    public static final class Submission {
        private final Appearances.Layer layer;
        private final RenderContext context;
        private final State state;
        private final WorldSpace space;
        private final boolean pivots;

        private Submission(Appearances.Layer layer, RenderContext context, State state, WorldSpace space) {
            this.layer = layer;
            this.context = context;
            this.state = state;
            this.space = space;
            pivots = layer.result() == Appearances.Result.REPLACED && requested(state.channels);
            // The host owns this buffer and can recycle it as soon as its render callback returns.
            state.channels = null;
        }

        public boolean replaces() { return layer.result() == Appearances.Result.REPLACED && layer.ready(context); }
        public boolean needsPivots() { return pivots; }

        private static boolean requested(FloatBuffer channels) {
            for (int i = PIVOT_REQUESTED; i < channels.limit(); i += STRIDE) {
                if (channels.get(i) != 0) return true;
            }
            return false;
        }

        public void submit() {
            layer.submit(context, space, state.mounts.isEmpty() ? null : this::equipment);
        }

        private void equipment(WorldSpace parent) {
            var instance = layer.instance();
            if (state.player.isSpectator()) return;
            for (var mount : state.mounts) {
                var stack = state.player.getItemBySlot(mount.slot);
                if (stack.isEmpty() || !instance.isVisible(mount.node)) continue;
                var id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                var anchor = instance.nodeTransform(mount.node, new Matrix4f());
                var poses = context.poses();
                poses.pushPose();
                try {
                    poses.mulPose(anchor);
                    EQUIPMENT.render(id, mount.slot.getName(), state.player, state, context, null,
                            parent == null ? null : parent.child(anchor));
                } finally {
                    poses.popPose();
                }
            }
        }
    }

    public static float[] hiddenGeometry(float[] bones) {
        var copy = bones.clone();
        for (int i = HIDE_MESH; i < copy.length; i += STRIDE) copy[i] = 1;
        return copy;
    }

    public static ByteBuffer hiddenGeometry(ByteBuffer bones) {
        var copy = ByteBuffer.allocateDirect(bones.remaining()).order(ByteOrder.nativeOrder());
        copy.put(0, bones, bones.position(), bones.remaining());
        var values = copy.asFloatBuffer();
        for (int i = HIDE_MESH; i < values.limit(); i += STRIDE) values.put(i, 1);
        return copy;
    }

    private static <T> Rig resolve(List<T> skeleton, Function<T, Bone> describe) {
        var joints = new HashMap<String, Joint>();
        for (int i = 0; i < skeleton.size(); i++) {
            var bone = describe.apply(skeleton.get(i));
            if (bone.name == null || bone.name.isBlank()) continue;
            if (joints.putIfAbsent(bone.name, new Joint(bone, i * STRIDE)) != null) {
                return new Rig(skeleton, Map.of());
            }
        }
        return new Rig(skeleton, Map.copyOf(joints));
    }

    public static <T> Submission prepare(Entity entity, View view, String source, List<T> skeleton, Function<T, Bone> describe,
                                         FloatBuffer channels, float partialTick, RenderContext context) {
        if (!(entity instanceof Player player) || player.isInvisible() || skeleton.isEmpty()
                || channels.remaining() != (long) skeleton.size() * STRIDE) return null;
        var id = SELECTIONS.get(player);
        if (id == null && source != null) id = PROFILES.get(source);
        if (id == null) id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
        if (view != View.BODY && !MODELS.hasView(id, view.key)) return null;
        if (!MODELS.contains(id, view.key)) return null;
        var first = skeleton.getFirst();
        var rig = RIGS.get(first);
        if (rig == null || !rig.source.refersTo(skeleton)) {
            rig = resolve(skeleton, describe);
            RIGS.put(first, rig);
        }
        var values = channels.slice();
        var state = new State(player, view, rig, values, partialTick);
        var space = WorldSpace.entity(player, context, view != View.BODY);
        var layer = MODELS.prepare(id, view.key, player, state, space).orElse(null);
        if (layer == null) return null;
        return new Submission(layer, context, state, space);
    }

    public static <T> Submission prepare(Entity entity, View view, String source, List<T> skeleton, Function<T, Bone> describe,
                                         ByteBuffer channels, float partialTick, RenderContext context) {
        if (channels == null || channels.remaining() % Float.BYTES != 0) return null;
        var values = channels.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer();
        return prepare(entity, view, source, skeleton, describe, values, partialTick, context);
    }

    public static <T> boolean render(Entity entity, View view, String source, List<T> skeleton, Function<T, Bone> describe,
                                     ByteBuffer channels, float partialTick, RenderContext context) {
        var submission = prepare(entity, view, source, skeleton, describe, channels, partialTick, context);
        if (submission == null) return false;
        submission.submit();
        return submission.replaces();
    }
}
