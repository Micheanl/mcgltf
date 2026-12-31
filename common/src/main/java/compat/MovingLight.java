package github.micheanl.mcgltf.compat;

import github.micheanl.mcgltf.LightEmitter;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;

abstract class MovingLight implements LightEmitter {
    private record Point(double x, double y, double z, int power) {}
    private static final Point OFF = new Point(0, 0, 0, 0);
    final Level level;
    private volatile Point current = OFF;
    private Point rendered = OFF;
    private long lastUpdate;

    MovingLight(Level level) {
        this.level = level;
    }

    final double x() { return current.x; }
    final double y() { return current.y; }
    final double z() { return current.z; }
    final int luminance() { return current.power; }

    abstract void track();
    abstract void untrack();
    abstract void rebuild(LevelRenderer renderer, int x, int y, int z);

    @Override
    public final void publish(State state, double strength) {
        int power = (int) Math.round(Math.min(Level.MAX_BRIGHTNESS, strength));
        if (power == 0 || Double.isFinite(state.range())) {
            remove();
            return;
        }
        var old = current;
        if (old.x != state.x() || old.y != state.y() || old.z != state.z() || old.power != power) {
            current = new Point(state.x(), state.y(), state.z(), power);
        }
        track();
    }

    @Override
    public final void remove() {
        if (current == OFF) return;
        current = OFF;
        untrack();
    }

    final boolean changed(int delayMillis) {
        return current != rendered && (rendered == OFF || delayMillis == 0
                || System.nanoTime() - lastUpdate >= TimeUnit.MILLISECONDS.toNanos(delayMillis));
    }

    final void reset() {
        lastUpdate = 0;
    }

    final boolean update(LevelRenderer renderer) {
        var next = current;
        if (rendered == next) return false;
        schedule(renderer, rendered, next);
        schedule(renderer, next, OFF);
        rendered = next;
        lastUpdate = System.nanoTime();
        return true;
    }

    final void clear(LevelRenderer renderer) {
        schedule(renderer, rendered, OFF);
        rendered = OFF;
    }

    private static int lower(double coordinate) {
        return SectionPos.blockToSectionCoord(coordinate - SectionPos.SECTION_HALF_SIZE);
    }

    private void schedule(LevelRenderer renderer, Point point, Point skip) {
        if (point == OFF) return;
        int x0 = lower(point.x);
        int y0 = lower(point.y);
        int z0 = lower(point.z);
        int sx = lower(skip.x);
        int sy = lower(skip.y);
        int sz = lower(skip.z);
        for (int z = z0; z <= z0 + 1; z++) {
            for (int y = y0; y <= y0 + 1; y++) {
                for (int x = x0; x <= x0 + 1; x++) {
                    if (skip != OFF && x >= sx && x <= sx + 1 && y >= sy && y <= sy + 1 && z >= sz && z <= sz + 1) {
                        continue;
                    }
                    rebuild(renderer, x, y, z);
                }
            }
        }
    }
}
