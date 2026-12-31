package github.micheanl.mcgltf;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import org.joml.Matrix4f;

public final class Rig {
    private final Model model;
    private final Map<String, List<Integer>> roles = new HashMap<>();
    private final Map<String, Integer> names = new HashMap<>();
    private final float[] rest;
    private final int[] order;

    Rig(Model model, Directory data) {
        this.model = model;
        var nodes = model.nodes();
        int count = nodes.size();
        rest = new float[Math.multiplyExact(count, 16)];
        order = new int[count];
        for (int id = 0; id < count; id++) {
            var node = nodes.get(id);
            order[id] = data.number();
            if (!node.name().isEmpty()) names.merge(node.name(), id, (a, b) -> -1);
            String role = data.text();
            if (!role.isBlank()) roles.computeIfAbsent(role, key -> new ArrayList<>()).add(id);
            for (int j = 0; j < 16; j++) rest[id * 16 + j] = data.value();
        }
        roles.replaceAll((key, group) -> List.copyOf(group));
    }

    public Model model() { return model; }

    public List<Integer> nodes(String role) {
        return roles.getOrDefault(role, List.of());
    }

    public OptionalInt find(String name) {
        var group = nodes(name);
        if (group.size() == 1) return OptionalInt.of(group.getFirst());
        int index = names.getOrDefault(name, -1);
        return group.isEmpty() && index >= 0 ? OptionalInt.of(index) : OptionalInt.empty();
    }

    public int node(String name) {
        return find(name).orElseThrow(() -> new IllegalArgumentException("Missing or ambiguous glTF node " + name));
    }

    public int morph(int node, String name) {
        var targets = model.nodes().get(node).morphTargets();
        int index = targets.indexOf(name);
        if (index < 0 || targets.lastIndexOf(name) != index) {
            throw new IllegalArgumentException("Missing or ambiguous morph target " + name);
        }
        return index;
    }

    void requireChain(int end) {
        int middle = model.nodes().get(end).parent();
        if (middle < 0 || model.nodes().get(middle).parent() < 0) {
            throw new IllegalArgumentException("A two-bone chain requires two parents for node " + end);
        }
    }

    public Matrix4f rest(int node, Matrix4f destination) {
        return destination.set(rest, 16 * Objects.checkIndex(node, order.length));
    }

    public Pose.Mask mask(int... nodes) {
        return mask(false, nodes);
    }

    public Pose.Mask subtree(int... roots) {
        return mask(true, roots);
    }

    private Pose.Mask mask(boolean descendants, int[] nodes) {
        int[] bits = new int[Math.ceilDiv(order.length, Integer.SIZE)];
        if (nodes.length == 0) throw new IllegalArgumentException("A bone mask requires a node");
        for (int id : nodes) {
            Objects.checkIndex(id, order.length);
            bits[id >>> 5] |= 1 << id;
        }
        if (descendants) {
            for (int id : order) {
                int parent = model.nodes().get(id).parent();
                if (parent >= 0 && (bits[parent >>> 5] & (1 << parent)) != 0) bits[id >>> 5] |= 1 << id;
            }
        }
        return new Pose.Mask(model, bits);
    }
}
