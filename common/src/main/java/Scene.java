package github.micheanl.mcgltf;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.Function;
import net.minecraft.world.entity.Entity;
import org.joml.Matrix4d;
import org.joml.Matrix4f;

public final class Scene {
    public record Subject(String source, String asset, String view, Object owner, WorldSpace space) {}

    public enum Stage { BASE, MOVEMENT, EQUIPMENT, CINEMATIC, CONSTRAINTS, SECONDARY }

    @FunctionalInterface
    public interface Controller {
        void apply(Subject subject, Pose pose);
    }

    @FunctionalInterface
    public interface Signal {
        double read(Entity entity, String view, float partialTick);
    }

    @FunctionalInterface
    public interface SocketProvider {
        boolean resolve(Entity entity, String view, String socket, float partialTick, Matrix4d world);
    }

    @FunctionalInterface
    public interface AttachmentProvider {
        boolean resolve(Entity entity, String view, String socket, float partialTick, Matrix4f transform);
    }

    public interface Carrier {
        boolean locateSocket(String source, String view, String socket, float partialTick, Matrix4d world);

        default int seatIndex(Entity rider) {
            var vehicle = rider.getVehicle();
            return vehicle == null ? -1 : vehicle.getPassengers().indexOf(rider);
        }

        default boolean controlsVehicle(Entity rider) {
            var vehicle = rider.getVehicle();
            return vehicle != null && vehicle.getControllingPassenger() == rider;
        }
    }

    @FunctionalInterface
    public interface Subscription extends AutoCloseable {
        @Override void close();
    }

    private record Layer(Stage stage, int priority, Controller controller) {}
    private record Source(String id, SocketProvider provider) {}
    private static final CopyOnWriteArrayList<Layer> LAYERS = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<Source> SOURCES = new CopyOnWriteArrayList<>();
    private static final ConcurrentHashMap<String, AttachmentProvider> ATTACHMENTS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Function<String, Signal>> SIGNALS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Sockets> POSES = new ConcurrentHashMap<>();
    private static final CopyOnWriteArrayList<BiConsumer<Subject, AnimationGraph.Event>> EVENTS = new CopyOnWriteArrayList<>();
    private static final ThreadLocal<IdentityHashMap<Entity, ArrayList<String>>> RESOLVING =
            ThreadLocal.withInitial(IdentityHashMap::new);

    private Scene() {}

    public static int seat(Entity rider) {
        var vehicle = rider.getVehicle();
        if (vehicle instanceof Carrier carrier) return carrier.seatIndex(rider);
        return vehicle == null ? -1 : vehicle.getPassengers().indexOf(rider);
    }

    public static boolean driver(Entity rider) {
        var vehicle = rider.getVehicle();
        if (vehicle instanceof Carrier carrier) return carrier.controlsVehicle(rider);
        return vehicle != null && vehicle.getControllingPassenger() == rider;
    }

    public static Subscription control(Stage stage, int priority, Controller controller) {
        var layer = new Layer(Objects.requireNonNull(stage), priority, Objects.requireNonNull(controller));
        LAYERS.add(layer);
        LAYERS.sort(Comparator.comparing(Layer::stage).thenComparingInt(Layer::priority));
        return () -> LAYERS.removeIf(value -> value == layer);
    }

    public static Subscription provide(String id, SocketProvider provider) {
        var source = new Source(Objects.requireNonNull(id), Objects.requireNonNull(provider));
        SOURCES.add(source);
        return () -> SOURCES.removeIf(value -> value == source);
    }

    public static Subscription attach(String id, AttachmentProvider provider) {
        if (ATTACHMENTS.putIfAbsent(id, provider) != null) throw new IllegalArgumentException("Duplicate attachment " + id);
        return () -> ATTACHMENTS.remove(id, provider);
    }

    public static Subscription inputs(String domain, Function<String, Signal> resolve) {
        if (domain.isBlank() || domain.contains(".") || SIGNALS.putIfAbsent(domain, resolve) != null) {
            throw new IllegalArgumentException("Invalid or duplicate input domain " + domain);
        }
        return () -> SIGNALS.remove(domain, resolve);
    }

    public static Signal signal(String name) {
        int dot = name.indexOf('.');
        var provider = dot < 0 ? null : SIGNALS.get(name.substring(0, dot));
        return provider == null ? null : provider.apply(name.substring(dot + 1));
    }

    public static Subscription listen(BiConsumer<Subject, AnimationGraph.Event> listener) {
        EVENTS.add(Objects.requireNonNull(listener));
        return () -> EVENTS.remove(listener);
    }

    static boolean hasListeners() { return !EVENTS.isEmpty() || Recording.current() != null; }

    static void emit(Subject subject, AnimationGraph.Event event) {
        Recording.event(subject, event);
        for (var listener : EVENTS) listener.accept(subject, event);
    }

    public static void apply(Stage stage, Subject subject, Pose pose) {
        if (LAYERS.isEmpty()) return;
        for (var layer : LAYERS) {
            if (layer.stage == stage) layer.controller.apply(subject, pose);
        }
    }

    public static Optional<Socket> socket(String source, Object owner, String view, String name) {
        var poses = POSES.get(source);
        if (poses != null) {
            var socket = poses.get(owner, view, name);
            if (socket.isPresent()) return socket;
        }
        return Appearances.find(source, owner, view, name);
    }

    public static void publish(Subject subject, ModelInstance instance, RenderContext context, Map<String, Integer> sockets) {
        var space = subject.space;
        POSES.computeIfAbsent(subject.source, key -> new Sockets()).capture(subject.owner, subject.view, instance,
                Map.copyOf(sockets), context.poses().last().pose(), space == null ? null : space.transform());
    }

    static void beginFrame(long frame) {
        for (var poses : POSES.values()) poses.beginFrame(frame);
    }

    public static boolean locate(String source, Entity entity, String view, String name, float partialTick, Matrix4d world) {
        if (entity == null) return false;
        var socket = socket(source, entity, view, name).orElse(null);
        if (socket != null && socket.world(world)) return true;
        return resolve(source, entity, view, name, partialTick, world, null);
    }

    static boolean resolve(String source, Entity entity, String view, String name, float partialTick,
                           Matrix4d world, Matrix4f local) {
        if (entity == null) return false;
        var active = RESOLVING.get();
        var requests = active.computeIfAbsent(entity, ignored -> new ArrayList<>());
        if (requests.contains(source)) return false;
        requests.add(source);
        try {
            if (local != null) {
                var attachment = ATTACHMENTS.get(source);
                return attachment != null && attachment.resolve(entity, view, name, partialTick, local)
                        && local.isFinite() && local.isAffine();
            }
            if (entity instanceof Carrier carrier && carrier.locateSocket(source, view, name, partialTick, world)) {
                return world.isFinite() && world.isAffine();
            }
            for (var candidate : SOURCES) {
                if (candidate.id.equals(source) && candidate.provider.resolve(entity, view, name, partialTick, world)) {
                    return world.isFinite() && world.isAffine();
                }
            }
            return false;
        } finally {
            requests.removeLast();
            if (requests.isEmpty()) active.remove(entity);
        }
    }
}
