package github.micheanl.mcgltf;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class LipSync {
    private record Cue(double start, double end, float[] weights) {}

    private final Model model;
    private final int node;
    private final double fade;
    private final int[] targets;
    private final List<Cue> cues;
    private final float[] neutral;

    public LipSync(Model model, int node, JsonObject timeline) {
        this.model = model;
        this.node = node;
        var names = model.nodes().get(node).morphTargets();
        fade = Motion.number(timeline, "fade", 0);
        if (fade < 0) throw new IllegalArgumentException("Invalid lip sync fade time");
        var mappings = new TreeMap<String, Map<Integer, Float>>();
        if (timeline.has("visemes")) {
            for (var entry : timeline.getAsJsonObject("visemes").entrySet()) {
                var values = new TreeMap<Integer, Float>();
                var shape = entry.getValue();
                if (shape.isJsonObject()) {
                    for (var target : shape.getAsJsonObject().entrySet()) {
                        float weight = target.getValue().getAsFloat();
                        if (!Float.isFinite(weight)) throw new IllegalArgumentException("Invalid viseme weight");
                        values.put(model.rig().morph(node, target.getKey()), weight);
                    }
                } else {
                    values.put(Motion.index(shape, names), 1f);
                }
                mappings.put(entry.getKey(), values);
            }
        } else {
            for (var element : Motion.required(timeline, "mouthCues").getAsJsonArray()) {
                var key = Motion.required(element.getAsJsonObject(), "value").getAsString();
                if (names.contains(key)) mappings.put(key, Map.of(model.rig().morph(node, key), 1f));
            }
        }
        targets = mappings.values().stream().flatMap(map -> map.keySet().stream())
                .mapToInt(Integer::intValue).distinct().sorted().toArray();
        if (targets.length == 0) throw new IllegalArgumentException("No matching mouth shapes");
        neutral = new float[targets.length];
        var shapes = new TreeMap<String, float[]>();
        mappings.forEach((key, values) -> {
            var weights = new float[targets.length];
            for (int i = 0; i < targets.length; i++) weights[i] = values.getOrDefault(targets[i], 0f);
            shapes.put(key, weights);
        });
        var intervals = new ArrayList<Cue>();
        double previous = 0;
        for (var element : Motion.required(timeline, "mouthCues").getAsJsonArray()) {
            var cue = element.getAsJsonObject();
            double start = Motion.required(cue, "start").getAsDouble();
            double end = Motion.required(cue, "end").getAsDouble();
            if (!Double.isFinite(start) || !Double.isFinite(end) || start < previous || end <= start) {
                throw new IllegalArgumentException("Expected ordered non-overlapping mouth cues");
            }
            String value = Motion.required(cue, "value").getAsString();
            intervals.add(new Cue(start, end, shapes.getOrDefault(value, neutral)));
            previous = end;
        }
        cues = List.copyOf(intervals);
    }

    public void sample(Pose pose, double seconds) {
        if (pose.model() != model || !Double.isFinite(seconds)) throw new IllegalArgumentException("Invalid speech sample");
        int low = 0;
        int high = cues.size();
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (cues.get(middle).start <= seconds) low = middle + 1;
            else high = middle;
        }
        Cue cue = low == 0 ? null : cues.get(low - 1);
        float[] from = neutral;
        float[] to = neutral;
        float blend = 1;
        if (cue != null && seconds < cue.end) {
            to = cue.weights;
            double duration = Math.min(fade, cue.end - cue.start);
            if (seconds - cue.start < duration) {
                Cue prior = low > 1 ? cues.get(low - 2) : null;
                if (prior != null && prior.end == cue.start) from = prior.weights;
                blend = (float) ((seconds - cue.start) / duration);
            }
        } else if (cue != null && seconds - cue.end < fade) {
            from = cue.weights;
            double gap = low == cues.size() ? fade : Math.min(fade, cues.get(low).start - cue.end);
            blend = (float) ((seconds - cue.end) / gap);
        }
        for (int i = 0; i < targets.length; i++) {
            pose.weight(node, targets[i], Math.fma(blend, to[i] - from[i], from[i]));
        }
    }
}
