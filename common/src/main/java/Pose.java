package github.micheanl.mcgltf;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import org.joml.Matrix4fc;
import org.joml.Quaternionfc;
import org.joml.Vector3fc;

public final class Pose {
    public enum Blend { REPLACE, ADDITIVE }

    public enum Property {
        METALLIC(8), ROUGHNESS(9), OCCLUSION(11), ALPHA_CUTOFF(12), CLEARCOAT(16),
        CLEARCOAT_ROUGHNESS(17), SPECULAR(27), TRANSMISSION(32), IRIDESCENCE(36),
        ANISOTROPY(40), SCATTER(42), DIFFUSE_TRANSMISSION(43);

        private final int component;

        Property(int component) { this.component = component; }
    }

    public enum Playback {
        ONCE, LOOP, PING_PONG;

        public float position(double seconds, float duration) {
            if (!Double.isFinite(seconds) || !Float.isFinite(duration) || duration < 0) {
                throw new IllegalArgumentException("Expected finite time and a nonnegative clip duration");
            }
            if (duration == 0) return 0;
            if (this == ONCE) return (float) Math.clamp(seconds, 0, duration);
            double period = this == LOOP ? duration : 2.0 * duration;
            double phase = seconds % period;
            if (phase < 0) phase += period;
            return (float) (phase > duration ? period - phase : phase);
        }
    }

    public static final class Mask {
        private final Model model;
        private final int[] bits;

        Mask(Model model, int[] bits) {
            this.model = model;
            this.bits = bits;
        }

        public boolean includes(int node) {
            Objects.checkIndex(node, model.nodes().size());
            return (bits[node >>> 5] & (1 << node)) != 0;
        }
    }

    private enum Operation {
        CLIP("clip"), FADE("fade"), ADDITIVE("plus"), ADDITIVE_FADE("meld"),
        POSITION("posn"), ROTATION("quat"), SCALE("size"),
        MOVE("move"), ROTATE("turn"), SCALE_BY("grow"),
        BONE("bone"), VISIBLE("show"), MORPH("morf"), WEIGHTS("wgts"), MATERIAL("skin"),
        INTENSITY("lamp"), EMISSION("glow"), COLOR("tint"), PROPERTY("prop"),
        WORLD("wrld"), FOLLOW("bind"), SPRING("sprg"), CONTACT("flex"), AIM("look"), REACH("limb"), FACE("face"), GRIP("grip");

        private final int tag;

        Operation(String code) {
            tag = ByteBuffer.wrap(code.getBytes(StandardCharsets.US_ASCII)).order(ByteOrder.LITTLE_ENDIAN).getInt();
        }
    }

    private final Model model;
    private final boolean direct;
    private ByteBuffer data;

    Pose(Model model) {
        this(model, false);
    }

    Pose(Model model, boolean direct) {
        this.model = model;
        this.direct = direct;
        data = allocate(256);
    }

    private ByteBuffer allocate(int size) {
        return (direct ? ByteBuffer.allocateDirect(size) : ByteBuffer.allocate(size)).order(ByteOrder.LITTLE_ENDIAN);
    }

    public Model model() { return model; }

    public Pose clear() {
        data.clear();
        return this;
    }

    ByteBuffer commands() {
        return data.duplicate().flip();
    }

    ByteBuffer exchange(ByteBuffer spare) {
        var replacement = spare == null ? allocate(data.capacity()) : spare.clear().order(ByteOrder.LITTLE_ENDIAN);
        var submitted = data.flip();
        data = replacement;
        return submitted;
    }

    private ByteBuffer begin(Operation operation, int index, int words) {
        int length = Math.multiplyExact(Math.addExact(words, 2), Integer.BYTES);
        if (data.remaining() < length) {
            int size = Math.max(Math.addExact(data.position(), length), Math.multiplyExact(data.capacity(), 2));
            data = allocate(size).put(data.flip());
        }
        return data.putInt(operation.tag).putInt(index);
    }

    private ByteBuffer edit(Operation operation, int node, int words) {
        return begin(operation, Objects.checkIndex(node, model.nodes().size()), words);
    }

    private int maskSize(Mask mask) {
        if (mask == null) return 0;
        if (mask.model != model) throw new IllegalArgumentException("Bone mask belongs to a different model");
        return mask.bits.length;
    }

    private Pose mask(Mask mask) {
        if (mask == null) data.putInt(0);
        else {
            data.putInt(mask.bits.length);
            for (int word : mask.bits) data.putInt(word);
        }
        return this;
    }

    private static float unit(float value) {
        if (!(value >= 0 && value <= 1)) throw new IllegalArgumentException("Expected a weight in [0, 1]");
        return value;
    }

    private float position(int clip, double seconds, Playback playback) {
        return playback.position(seconds, model.animations().get(clip).durationSeconds());
    }

    public Pose sample(int clip, double seconds, Playback playback) {
        return layer(clip, seconds, playback, 1, Blend.REPLACE, null);
    }

    public Pose layer(int clip, double seconds, Playback playback, float weight, Blend blend, Mask mask) {
        float time = position(clip, seconds, playback);
        var operation = switch (blend) {
            case REPLACE -> Operation.CLIP;
            case ADDITIVE -> Operation.ADDITIVE;
        };
        if (unit(weight) == 0) return this;
        begin(operation, clip, 3 + maskSize(mask)).putFloat(time).putFloat(weight);
        return mask(mask);
    }

    public Pose crossFade(int from, double fromSeconds, Playback fromPlayback,
                          int to, double toSeconds, Playback toPlayback, float progress, Mask mask) {
        return crossFade(from, fromSeconds, fromPlayback, to, toSeconds, toPlayback, progress, 1, Blend.REPLACE, mask);
    }

    public Pose crossFade(int from, double fromSeconds, Playback fromPlayback,
                          int to, double toSeconds, Playback toPlayback, float progress, float weight, Blend blend, Mask mask) {
        float source = position(from, fromSeconds, fromPlayback);
        float destination = position(to, toSeconds, toPlayback);
        unit(progress);
        if (unit(weight) == 0) return this;
        var operation = Objects.requireNonNull(blend) == Blend.ADDITIVE ? Operation.ADDITIVE_FADE : Operation.FADE;
        begin(operation, from, 6 + maskSize(mask)).putFloat(source).putFloat(weight)
                .putInt(to).putFloat(destination).putFloat(progress);
        return mask(mask);
    }

    public Pose translation(int node, float x, float y, float z) {
        edit(Operation.POSITION, node, 3).putFloat(x).putFloat(y).putFloat(z);
        return this;
    }

    public Pose translate(int node, float x, float y, float z) {
        edit(Operation.MOVE, node, 3).putFloat(x).putFloat(y).putFloat(z);
        return this;
    }

    public Pose rotation(int node, Quaternionfc rotation) {
        return quaternion(Operation.ROTATION, node, rotation);
    }

    public Pose rotate(int node, Quaternionfc rotation) {
        return quaternion(Operation.ROTATE, node, rotation);
    }

    public Pose rotate(int node, Vector3fc axis, float radians) {
        float half = radians * 0.5f;
        float sin = (float) Math.sin(half) / axis.length();
        edit(Operation.ROTATE, node, 4).putFloat(axis.x() * sin).putFloat(axis.y() * sin)
                .putFloat(axis.z() * sin).putFloat((float) Math.cos(half));
        return this;
    }

    private Pose quaternion(Operation operation, int node, Quaternionfc rotation) {
        Objects.requireNonNull(rotation);
        edit(operation, node, 4).putFloat(rotation.x()).putFloat(rotation.y())
                .putFloat(rotation.z()).putFloat(rotation.w());
        return this;
    }

    public Pose scale(int node, float x, float y, float z) {
        edit(Operation.SCALE, node, 3).putFloat(x).putFloat(y).putFloat(z);
        return this;
    }

    public Pose scaleBy(int node, float x, float y, float z) {
        edit(Operation.SCALE_BY, node, 3).putFloat(x).putFloat(y).putFloat(z);
        return this;
    }

    public Pose joint(int node, float restX, float restY, float restZ, FloatBuffer channels, int offset,
                      float xUnit, float yUnit, float zUnit) {
        Objects.checkFromIndexSize(offset, 11, channels.limit());
        var buffer = edit(Operation.BONE, node, 13);
        buffer.putFloat(restX).putFloat(restY).putFloat(restZ);
        buffer.putFloat(channels.get(offset)).putFloat(channels.get(offset + 1)).putFloat(channels.get(offset + 2));
        buffer.putFloat(xUnit * channels.get(offset + 3)).putFloat(yUnit * channels.get(offset + 4))
                .putFloat(zUnit * channels.get(offset + 5));
        buffer.putFloat(channels.get(offset + 6)).putFloat(channels.get(offset + 7)).putFloat(channels.get(offset + 8));
        int hidden = channels.get(offset + 9) == 1 ? 1 : 0;
        if (channels.get(offset + 10) == 1) hidden |= 2;
        buffer.putInt(hidden);
        return this;
    }

    public Pose visible(int node, boolean visible) {
        edit(Operation.VISIBLE, node, 1).putInt(visible ? 1 : 0);
        return this;
    }

    public Pose weights(int node, float... weights) {
        if (model.nodes().get(node).morphTargets().size() != weights.length) {
            throw new IllegalArgumentException("Expected one weight per morph target");
        }
        var buffer = edit(Operation.WEIGHTS, node, weights.length);
        for (float weight : weights) buffer.putFloat(weight);
        return this;
    }

    public Pose weight(int node, int target, float weight) {
        Objects.checkIndex(target, model.nodes().get(node).morphTargets().size());
        edit(Operation.MORPH, node, 2).putInt(target).putFloat(weight);
        return this;
    }

    public Pose material(int node, int material) {
        Objects.checkIndex(material, model.materials().size());
        edit(Operation.MATERIAL, node, 1).putInt(material);
        return this;
    }

    public Pose intensity(int light, float intensity) {
        begin(Operation.INTENSITY, Objects.checkIndex(light, model.lights().size()), 1).putFloat(intensity);
        return this;
    }

    public Pose emission(int material, float red, float green, float blue, float strength) {
        begin(Operation.EMISSION, Objects.checkIndex(material, model.materials().size()), 4)
                .putFloat(red).putFloat(green).putFloat(blue).putFloat(strength);
        return this;
    }

    public Pose color(int material, float red, float green, float blue, float alpha) {
        begin(Operation.COLOR, Objects.checkIndex(material, model.materials().size()), 4)
                .putFloat(red).putFloat(green).putFloat(blue).putFloat(alpha);
        return this;
    }

    public Pose property(int material, Property property, float value) {
        unit(value);
        int component = Objects.requireNonNull(property).component;
        begin(Operation.PROPERTY, Objects.checkIndex(material, model.materials().size()), 2)
                .putInt(component).putFloat(value);
        return this;
    }

    public Pose follow(int node, Matrix4fc modelSpace) {
        return matrix(Operation.FOLLOW, node, modelSpace);
    }

    public Pose world(int node, Matrix4fc modelSpace) {
        return matrix(Operation.WORLD, node, modelSpace);
    }

    private Pose matrix(Operation operation, int node, Matrix4fc modelSpace) {
        if (!modelSpace.isAffine() || !modelSpace.isFinite()) {
            throw new IllegalArgumentException("Expected a finite model-space transform");
        }
        edit(operation, node, 16);
        modelSpace.get(data.position(), data);
        data.position(data.position() + Geometry.MATRIX_SIZE);
        return this;
    }

    public record Collider(int node, float ax, float ay, float az, float bx, float by, float bz, float radius) {
        public Collider {
            if (node < 0 || !Float.isFinite(ax) || !Float.isFinite(ay) || !Float.isFinite(az)
                    || !Float.isFinite(bx) || !Float.isFinite(by) || !Float.isFinite(bz)
                    || !Float.isFinite(radius) || radius < 0) throw new IllegalArgumentException("Invalid bone collider");
        }

        public static Collider capsule(int node, Vector3fc start, Vector3fc end, float radius) {
            return new Collider(node, start.x(), start.y(), start.z(), end.x(), end.y(), end.z(), radius);
        }

        public static Collider sphere(int node, Vector3fc center, float radius) {
            return capsule(node, center, center, radius);
        }
    }

    public Pose spring(int node, Vector3fc tip, double seconds, float frequencyHz, float weight) {
        return spring(node, tip, seconds, frequencyHz, weight, 0, null, List.of());
    }

    public Pose spring(int node, Vector3fc tip, double seconds, float frequencyHz, float weight,
                       float radius, Vector3fc acceleration, List<Collider> colliders) {
        if (!tip.isFinite() || tip.lengthSquared() == 0 || !Double.isFinite(seconds)
                || !Float.isFinite(frequencyHz) || frequencyHz <= 0) {
            throw new IllegalArgumentException("Expected a bone tip, finite time and positive spring frequency");
        }
        boolean dynamic = acceleration != null || radius != 0 || !colliders.isEmpty();
        if (!Float.isFinite(radius) || radius < 0 || acceleration != null && !acceleration.isFinite()) {
            throw new IllegalArgumentException("Invalid spring radius or acceleration");
        }
        for (var collider : colliders) Objects.checkIndex(collider.node, model.nodes().size());
        unit(weight);
        int words = dynamic ? Math.addExact(12, Math.multiplyExact(8, colliders.size())) : 7;
        var output = edit(dynamic ? Operation.CONTACT : Operation.SPRING, node, words);
        output.putFloat(tip.x()).putFloat(tip.y()).putFloat(tip.z())
                .putDouble(seconds).putFloat(frequencyHz).putFloat(weight);
        if (dynamic) {
            output.putFloat(radius);
            if (acceleration == null) output.putLong(0).putInt(0);
            else output.putFloat(acceleration.x()).putFloat(acceleration.y()).putFloat(acceleration.z());
            output.putInt(colliders.size());
            for (var shape : colliders) {
                output.putInt(shape.node).putFloat(shape.ax).putFloat(shape.ay).putFloat(shape.az)
                        .putFloat(shape.bx).putFloat(shape.by).putFloat(shape.bz).putFloat(shape.radius);
            }
        }
        return this;
    }

    public Pose aim(int node, Vector3fc localAxis, Vector3fc target, float weight) {
        return constraint(Operation.AIM, node, localAxis, target, weight);
    }

    public Pose reach(int end, Vector3fc target, Vector3fc pole, float weight) {
        return constraint(Operation.REACH, end, target, pole, weight);
    }

    public Pose aim(int node, Vector3fc localAxis, int target, Vector3fc offset, float weight) {
        Objects.checkIndex(target, model.nodes().size());
        Objects.requireNonNull(localAxis);
        Objects.requireNonNull(offset);
        if (unit(weight) == 0) return this;
        edit(Operation.FACE, node, 8).putFloat(localAxis.x()).putFloat(localAxis.y()).putFloat(localAxis.z())
                .putInt(target).putFloat(offset.x()).putFloat(offset.y()).putFloat(offset.z()).putFloat(weight);
        return this;
    }

    public Pose reach(int end, int target, Vector3fc offset, Vector3fc pole, float weight) {
        Objects.checkIndex(target, model.nodes().size());
        Objects.requireNonNull(offset);
        Objects.requireNonNull(pole);
        if (unit(weight) == 0) return this;
        edit(Operation.GRIP, end, 8).putInt(target).putFloat(offset.x()).putFloat(offset.y()).putFloat(offset.z())
                .putFloat(pole.x()).putFloat(pole.y()).putFloat(pole.z()).putFloat(weight);
        return this;
    }

    private Pose constraint(Operation operation, int node, Vector3fc a, Vector3fc b, float weight) {
        Objects.requireNonNull(a);
        Objects.requireNonNull(b);
        if (unit(weight) == 0) return this;
        edit(operation, node, 7).putFloat(a.x()).putFloat(a.y()).putFloat(a.z())
                .putFloat(b.x()).putFloat(b.y()).putFloat(b.z()).putFloat(weight);
        return this;
    }
}
