package github.micheanl.mcgltf;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

final class Sockets {
    private final Map<Object, Map<String, Frame>> frames = new IdentityHashMap<>();

    private static final class Frame {
        final Matrix4f view = new Matrix4f();
        final Matrix4d world = new Matrix4d();
        ModelInstance source;
        Map<String, Integer> names;
        long revision;
        long frame;
        boolean placed;

        boolean current() {
            return frame == TextureResources.frame() && source.revision == revision && !source.isClosed();
        }
    }

    static int node(Model model, JsonElement value) {
        var key = value.getAsJsonPrimitive();
        if (!key.isNumber()) return model.rig().node(key.getAsString());
        int index = key.getAsInt();
        if (key.getAsDouble() != index || index < 0 || index >= model.nodes().size()) {
            throw new IllegalArgumentException("Invalid glTF node " + key);
        }
        return index;
    }

    static Map<String, Integer> bind(Model model, JsonObject description) {
        if (!description.has("sockets")) return Map.of();
        var bindings = new HashMap<String, Integer>();
        for (var entry : description.getAsJsonObject("sockets").entrySet()) {
            if (entry.getKey().isBlank()) throw new IllegalArgumentException("Socket name is empty");
            bindings.put(entry.getKey(), node(model, entry.getValue()));
        }
        return Map.copyOf(bindings);
    }

    synchronized void capture(Object owner, String view, ModelInstance instance, Map<String, Integer> names,
                              Matrix4fc modelToView, Matrix4dc modelToWorld) {
        var current = frames.computeIfAbsent(owner, ignored -> new HashMap<>())
                .computeIfAbsent(view, ignored -> new Frame());
        current.source = instance;
        current.revision = instance.revision;
        current.names = names;
        current.view.set(modelToView);
        current.placed = modelToWorld != null;
        if (current.placed) current.world.set(modelToWorld);
        current.frame = TextureResources.frame();
    }

    private Frame frame(Object owner, String view) {
        var views = frames.get(owner);
        return views == null ? null : views.get(view);
    }

    synchronized Optional<PoseSnapshot> snapshot(Object owner, String view) {
        var current = frame(owner, view);
        if (current == null) return Optional.empty();
        synchronized (current.source) {
            return current.current() ? Optional.of(current.source.snapshot()) : Optional.empty();
        }
    }

    synchronized Optional<Socket> get(Object owner, String view, String name) {
        var current = frame(owner, view);
        if (current == null) return Optional.empty();
        var instance = current.source;
        synchronized (instance) {
            if (!current.current()) return Optional.empty();
            var target = current.names.get(name);
            int node = target == null ? instance.model().rig().find(name).orElse(-1) : target;
            if (node < 0 || !instance.isVisible(node)) return Optional.empty();
            var local = instance.nodeTransform(node, new Matrix4f());
            return Optional.of(Socket.capture(instance, node, local, current.view, current.placed ? current.world : null));
        }
    }

    synchronized void beginFrame(long frame) {
        if (frames.isEmpty()) return;
        frames.values().removeIf(views -> {
            views.values().removeIf(view -> view.frame < frame - 1);
            return views.isEmpty();
        });
    }

    synchronized void clear() {
        frames.clear();
    }
}
