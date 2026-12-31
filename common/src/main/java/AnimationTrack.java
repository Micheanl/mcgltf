package github.micheanl.mcgltf;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

public final class AnimationTrack {
    public record Clip(int animation, Pose.Playback playback, double speed) {
        public Clip {
            Objects.requireNonNull(playback);
            if (!Double.isFinite(speed)) throw new IllegalArgumentException("Invalid animation speed");
        }

        double position(Model model, double elapsed) {
            double seconds = elapsed * speed;
            return speed < 0 ? seconds + model.animations().get(animation).durationSeconds() : seconds;
        }
    }

    public record Marker(double seconds, String name) {
        public Marker {
            if (!Double.isFinite(seconds) || seconds < 0) throw new IllegalArgumentException("Invalid marker time");
            Objects.requireNonNull(name);
        }
    }

    private final Model model;
    private final Pose.Mask mask;
    private Clip previous;
    private Clip current;
    private double previousStart;
    private double start;
    private double duration;
    private double cursor;
    private List<Marker> markers = List.of();

    public AnimationTrack(Model model, Pose.Mask mask) {
        this.model = Objects.requireNonNull(model);
        this.mask = mask;
    }

    public void play(Clip clip, double seconds, double fadeSeconds) {
        if (!Double.isFinite(seconds) || !Double.isFinite(fadeSeconds) || fadeSeconds < 0) {
            throw new IllegalArgumentException("Expected a finite start and a nonnegative fade duration");
        }
        Objects.checkIndex(clip.animation(), model.animations().size());
        previous = fadeSeconds == 0 ? null : current;
        previousStart = start;
        current = clip;
        start = seconds;
        duration = fadeSeconds;
        cursor = seconds;
        markers = List.of();
    }

    public void markers(List<Marker> values) {
        if (current == null) throw new IllegalStateException("Select an animation first");
        float limit = model.animations().get(current.animation()).durationSeconds();
        for (var marker : values) {
            if (marker.seconds() > limit) throw new IllegalArgumentException("Marker exceeds animation duration");
        }
        markers = values.stream().sorted(Comparator.comparingDouble(Marker::seconds)).toList();
    }

    public void stop() {
        current = null;
        previous = null;
        markers = List.of();
    }

    public boolean select(Clip clip, double seconds, double fadeSeconds) {
        if (Objects.requireNonNull(clip).equals(current)) return false;
        play(clip, seconds, fadeSeconds);
        return true;
    }

    public void sample(Pose pose, double seconds) {
        sample(pose, seconds, 1, Pose.Blend.REPLACE);
    }

    public void sample(Pose pose, double seconds, float weight, Pose.Blend blend) {
        if (pose.model() != model || !Double.isFinite(seconds)) throw new IllegalArgumentException("Invalid track sample");
        if (current == null) return;
        if (seconds < start) {
            if (previous != null && seconds >= previousStart) {
                pose.layer(previous.animation(), previous.position(model, seconds - previousStart), previous.playback(),
                        weight, blend, mask);
            }
            return;
        }
        double elapsed = seconds - start;
        double position = current.position(model, elapsed);
        float progress = elapsed >= duration ? 1 : (float) (elapsed / duration);
        if (previous == null || progress >= 1) {
            pose.layer(current.animation(), position, current.playback(), progress * weight, blend, mask);
        } else {
            pose.crossFade(previous.animation(), previous.position(model, seconds - previousStart), previous.playback(),
                    current.animation(), position, current.playback(), progress, weight, blend, mask);
        }
    }

    public void seek(double seconds) {
        if (!Double.isFinite(seconds)) throw new IllegalArgumentException("Invalid event cursor");
        cursor = seconds;
    }

    public void advance(double seconds, Consumer<Marker> listener) {
        Objects.requireNonNull(listener);
        double before = cursor;
        seek(seconds);
        if (current == null || seconds <= before || seconds <= start || markers.isEmpty()) return;
        double length = model.animations().get(current.animation()).durationSeconds();
        if (length <= 0 || current.speed() == 0) return;
        double from = Math.max(0, before - start) * Math.abs(current.speed());
        double to = (seconds - start) * Math.abs(current.speed());
        if (!Double.isFinite(to)) throw new IllegalArgumentException("Invalid animation interval");
        long first = (long) Math.floor(from / length);
        long last = (long) Math.floor(to / length);
        if (current.playback() == Pose.Playback.ONCE) {
            if (first > 0) return;
            last = 0;
        }
        var events = markers;
        boolean reverse = current.speed() < 0;
        boolean bounce = current.playback() == Pose.Playback.PING_PONG;
        for (long cycle = first; cycle <= last; cycle++) {
            boolean backwards = reverse ^ (bounce && (cycle & 1) != 0);
            for (var marker : backwards ? events.reversed() : events) {
                double offset = backwards ? length - marker.seconds() : marker.seconds();
                if (bounce && offset == 0) continue;
                double at = cycle * length + offset;
                if (at > from && at <= to) listener.accept(marker);
            }
            if (cycle == last) break;
        }
    }
}
