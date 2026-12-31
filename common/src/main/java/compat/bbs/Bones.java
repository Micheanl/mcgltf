package github.micheanl.mcgltf.compat.bbs;

import github.micheanl.mcgltf.Model;
import github.micheanl.mcgltf.Pose;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import mchorse.bbs_mod.cubic.IBoneHierarchy;
import mchorse.bbs_mod.settings.values.core.ValuePose;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class Bones {
    private final Model model;
    private final Map<String, Integer> indices;
    private final Map<String, List<Target>> shapes = new LinkedHashMap<>();
    private final Map<String, Integer> clips;
    private final Map<String, Integer> variants;
    private final List<String> scenes;
    private final List<String> materials;
    private final Map<Integer, Pose.Mask> masks = new HashMap<>();
    private final boolean additional = Entrypoints.atLeast(7);
    private final List<String> names;
    private final Quaternionf rotation = new Quaternionf();

    private record Target(int node, int index) {}

    Bones(Model model) {
        this.model = model;
        var indices = new LinkedHashMap<String, Integer>();
        clips = labels(model.animations().stream().map(Model.Animation::name).toList());
        variants = labels(model.variants());
        materials = List.copyOf(labels(model.materials()).keySet());
        scenes = List.copyOf(labels(model.scenes().stream().map(Model.Scene::name).toList()).keySet());
        var nodes = model.nodes();
        for (int id = 0; id < nodes.size(); id++) {
            var node = nodes.get(id);
            var name = node.name();
            if (name.isBlank() || model.rig().find(name).orElse(-1) != id) {
                name = name + "[" + id + "]";
                while (indices.containsKey(name) || model.rig().find(name).isPresent()) name += "_";
            }
            indices.put(name, id);
            var targets = node.morphTargets();
            for (int i = 0; i < targets.size(); i++) {
                shapes.computeIfAbsent(targets.get(i), key -> new ArrayList<>()).add(new Target(id, i));
            }
        }
        names = List.copyOf(indices.keySet());
        this.indices = Map.copyOf(indices);
    }

    private static Map<String, Integer> labels(List<String> names) {
        var occupied = new HashSet<>(names);
        var result = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            if (name.isBlank() || result.containsKey(name)) {
                name = (name.isBlank() ? "" : name + " ") + "[" + i + "]";
                while (!occupied.add(name)) name += "_";
            }
            result.put(name, i);
        }
        return result;
    }

    Model model() { return model; }
    List<String> names() { return names; }
    Map<String, Integer> indices() { return indices; }
    List<String> materials() { return materials; }
    int index(String name) { return indices.getOrDefault(name, -1); }
    List<String> scenes() { return scenes; }
    Set<String> clips() { return clips.keySet(); }
    int clip(String name) { return clips.getOrDefault(name, -1); }
    Set<String> variants() { return variants.keySet(); }
    int variant(String name) { return variants.getOrDefault(name, -1); }
    Set<String> shapes() { return new LinkedHashSet<>(shapes.keySet()); }

    void apply(ModelForm form, Pose pose, boolean modern) {
        transforms(form.pose, pose, modern);
        transforms(form.overlay, pose, modern);
        if (additional) {
            for (var layer : form.additionalOverlays) transforms(layer, pose, true);
        }
        for (var entry : form.shapeKeys.get().shapeKeys.entrySet()) {
            var targets = shapes.get(entry.getKey());
            if (targets == null) continue;
            for (var target : targets) pose.weight(target.node, target.index, entry.getValue());
        }
        form.surfaces.apply(pose);
        int end = index(form.end.get());
        int goal = index(form.goal.get());
        if (end < 0 || goal < 0 || end == goal) return;
        int parent = model.nodes().get(end).parent();
        if (parent < 0 || model.nodes().get(parent).parent() < 0) return;
        pose.reach(end, goal, new Vector3f(), new Vector3f(form.poleX.get(), form.poleY.get(), form.poleZ.get()),
                Math.clamp(form.influence.get(), 0, 1));
    }

    void layer(ModelForm form, Pose pose, double time, Pose.Playback playback) {
        int clip = clip(form.layer.get());
        if (clip < 0 || form.layerWeight.get() <= 0) return;
        int root = index(form.layerRoot.get());
        if (root < 0 && !form.layerRoot.get().isBlank()) return;
        var mask = root < 0 ? null : masks.computeIfAbsent(root, id -> model.rig().subtree(id));
        pose.layer(clip, time + form.layerOffset.get(), playback, Math.clamp(form.layerWeight.get(), 0, 1),
                form.additive.get() ? Pose.Blend.ADDITIVE : Pose.Blend.REPLACE, mask);
    }

    private void transforms(ValuePose values, Pose pose, boolean modern) {
        for (var entry : values.get().transforms.entrySet()) {
            int node = index(entry.getKey());
            if (node < 0) continue;
            var value = entry.getValue();
            if (modern && !value.visible) {
                pose.visible(node, false);
                continue;
            }
            var delta = value.translate;
            var scale = value.scale;
            if (delta.lengthSquared() != 0) pose.translate(node, delta.x, delta.y, delta.z);
            if (scale.x != 1 || scale.y != 1 || scale.z != 1) pose.scaleBy(node, scale.x, scale.y, scale.z);
            var turn = modern ? value.createRotation() : rotation.setFromNormalized(value.createRotationMatrix());
            if (turn.w != 1 || turn.x != 0 || turn.y != 0 || turn.z != 0) pose.rotate(node, turn);
        }
    }

    static final class Hierarchy implements IBoneHierarchy {
        private final List<String> roots = new ArrayList<>();
        private final Map<String, List<String>> children = new HashMap<>();
        private final Map<String, String> parents = new HashMap<>();

        Hierarchy(Bones bones) {
            for (int id = 0; id < bones.names.size(); id++) {
                String name = bones.names.get(id);
                int parent = bones.model.nodes().get(id).parent();
                if (parent < 0) roots.add(name);
                else {
                    String owner = bones.names.get(parent);
                    parents.put(name, owner);
                    children.computeIfAbsent(owner, key -> new ArrayList<>()).add(name);
                }
            }
        }

        @Override
        public Collection<String> getRootGroupKeys() { return roots; }

        @Override
        public Collection<String> getDirectChildrenKeys(String key) { return children.getOrDefault(key, List.of()); }

        @Override
        public String getParentGroupKey(String key) { return parents.get(key); }
    }
}
