package github.micheanl.mcgltf;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class BlendTree {
    public record Point(float threshold, AnimationTrack.Clip clip) {
        public Point {
            if (!Float.isFinite(threshold)) throw new IllegalArgumentException("Expected a finite blend threshold");
            Objects.requireNonNull(clip);
        }
    }

    private final Model model;
    private final List<Point> points;
    private final Pose.Mask mask;

    public BlendTree(Model model, List<Point> points, Pose.Mask mask) {
        this.model = Objects.requireNonNull(model);
        this.mask = mask;
        if (points.isEmpty()) throw new IllegalArgumentException("A blend tree requires animation clips");
        this.points = points.stream().sorted(Comparator.comparingDouble(Point::threshold)).toList();
        float last = Float.NEGATIVE_INFINITY;
        for (var point : this.points) {
            if (point.threshold <= last) throw new IllegalArgumentException("Duplicate blend threshold " + last);
            Objects.checkIndex(point.clip.animation(), model.animations().size());
            last = point.threshold;
        }
    }

    public void sample(Pose pose, float parameter, double seconds) {
        if (pose.model() != model || !Float.isFinite(parameter) || !Double.isFinite(seconds)) {
            throw new IllegalArgumentException("Invalid blend tree sample");
        }
        int low = 0;
        int high = points.size();
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (parameter < points.get(middle).threshold) high = middle;
            else low = middle + 1;
        }
        var left = points.get(Math.max(0, low - 1));
        var a = left.clip;
        if (low == 0 || low == points.size() || parameter == left.threshold) {
            pose.layer(a.animation(), a.position(model, seconds), a.playback(), 1, Pose.Blend.REPLACE, mask);
            return;
        }
        var right = points.get(low);
        var b = right.clip;
        float progress = (float) ((parameter - (double) left.threshold) / (right.threshold - (double) left.threshold));
        pose.crossFade(a.animation(), a.position(model, seconds), a.playback(),
                b.animation(), b.position(model, seconds), b.playback(), progress, mask);
    }
}
