package github.micheanl.mcgltf;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.ToDoubleFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;

final class PunctualLights implements WorldLighting.Sources {
    private static final Set<PunctualLights> ACTIVE = new HashSet<>();
    private static WeakReference<Level> world = new WeakReference<>(null);

    private final ModelInstance model;
    private final ToDoubleFunction<ModelInstance.Light> luminance;
    private final ArrayList<Binding> bindings = new ArrayList<>();
    private final ModelInstance.Light[] lights;
    private final double[] strengths;
    private final Matrix4d placement = new Matrix4d();
    private final Matrix4f local = new Matrix4f();
    private final Matrix4d transform = new Matrix4d();
    private final Vector3d scale = new Vector3d();
    private long revision = -1;
    private volatile boolean closed;

    private static final class Binding {
        final int node;
        final int copy;
        final int index;
        final Model.LightType type;
        final LightEmitter emitter;
        LightEmitter.State state;

        Binding(int node, int copy, int index, Model.LightType type, LightEmitter emitter) {
            this.node = node;
            this.copy = copy;
            this.index = index;
            this.type = type;
            this.emitter = emitter;
        }
    }

    static void syncLevel() {
        if (ACTIVE.isEmpty()) return;
        var client = Minecraft.getInstance();
        if (!client.isSameThread()) return;
        if (client.level == null || world.get() != client.level) {
            release(List.copyOf(ACTIVE), PunctualLights::close);
        }
    }

    PunctualLights(ModelInstance model, ToDoubleFunction<ModelInstance.Light> luminance) {
        this.model = model;
        this.luminance = luminance;
        lights = new ModelInstance.Light[model.model().lights().size()];
        strengths = new double[lights.length];
    }

    boolean bind(Level level, LightEmitter.Factory factory) {
        syncLevel();
        var asset = model.model();
        for (int node = 0; node < asset.nodes().size(); node++) {
            int index = asset.nodes().get(node).light();
            if (index < 0) continue;
            var type = asset.lights().get(index).type();
            var light = model.light(index);
            for (int copy = 0; copy < model.placementCount(); copy++) {
                var emitter = factory.create(level, type, light);
                if (emitter != null) bindings.add(new Binding(node, copy, index, type, emitter));
            }
        }
        if (bindings.isEmpty()) return false;
        if (world.get() != level) world = new WeakReference<>(level);
        model.track(this);
        ACTIVE.add(this);
        return true;
    }

    @Override
    public void update(Matrix4dc modelToWorld) {
        var client = Minecraft.getInstance();
        if (!client.isSameThread()) throw new IllegalStateException("Update lights on the client thread");
        if (closed || client.level == null || world.get() != client.level || model.isClosed()) {
            close();
            return;
        }
        if (!modelToWorld.isFinite() || !modelToWorld.isAffine()) {
            throw new IllegalArgumentException("Expected a finite affine model transform");
        }
        model.withPose(() -> {
            if (revision == model.revision && placement.equals(modelToWorld)) return;
            placement.set(modelToWorld);
            Arrays.fill(lights, null);
            for (var binding : bindings) {
                binding.state = model.isVisible(binding.node) ? capture(binding) : null;
            }
            revision = model.revision;
        });
        // The caller's luminance may change even while the pose stays fixed.
        for (int i = 0; i < lights.length; i++) {
            var light = lights[i];
            if (light == null) continue;
            double power = luminance.applyAsDouble(light);
            if (!Double.isFinite(power)) throw new IllegalArgumentException("Expected finite luminance");
            strengths[i] = power;
        }
        for (var binding : bindings) {
            if (closed) return;
            double power = strengths[binding.index];
            if (binding.state == null || power <= 0) binding.emitter.remove();
            else binding.emitter.publish(binding.state, power);
        }
    }

    private LightEmitter.State capture(Binding binding) {
        var light = lights[binding.index];
        if (light == null) {
            light = model.light(binding.index);
            if (light.intensity() <= 0) return null;
            lights[binding.index] = light;
        }
        placement.mul(model.placement(binding.copy, local), transform);
        transform.getScale(scale);
        transform.mul(model.nodeTransform(binding.node, local), transform);
        double range = Float.isFinite(light.range())
                ? light.range() * Math.max(scale.x, Math.max(scale.y, scale.z)) : Double.POSITIVE_INFINITY;
        if (!transform.isFinite() || range <= 0) return null;
        double factor = 0;
        if (binding.type != Model.LightType.POINT) {
            double length = Math.hypot(Math.hypot(transform.m20(), transform.m21()), transform.m22());
            if (length == 0) return null;
            factor = -1 / length;
        }
        return new LightEmitter.State(light, range, transform.m30(), transform.m31(), transform.m32(),
                transform.m20() * factor, transform.m21() * factor, transform.m22() * factor);
    }

    static <T> void release(Iterable<T> sources, Consumer<T> remove) {
        RuntimeException failure = null;
        for (var source : sources) {
            try {
                remove.accept(source);
            } catch (RuntimeException e) {
                if (failure == null) failure = e;
                else if (failure != e) failure.addSuppressed(e);
            }
        }
        if (failure != null) throw failure;
    }

    @Override
    public void close() {
        synchronized (model) {
            if (closed) return;
            closed = true;
            model.untrack(this);
        }
        Minecraft.getInstance().execute(() -> {
            ACTIVE.remove(this);
            release(bindings, binding -> binding.emitter.remove());
        });
    }
}
