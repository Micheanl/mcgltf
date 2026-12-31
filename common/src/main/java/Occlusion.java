package github.micheanl.mcgltf;

import dev.tr7zw.entityculling.EntityCullingModBase;
import dev.tr7zw.entityculling.versionless.api.CullingProvider;
import dev.tr7zw.entityculling.versionless.api.EntityCullingAPIVersionless;
import dev.tr7zw.entityculling.versionless.occlusionculling.util.Vec3d;
import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class Occlusion {
    private static final long LIFETIME = TimeUnit.MILLISECONDS.toNanos(SharedConstants.MILLIS_PER_TICK);
    private static volatile boolean installed;
    private static volatile Occlusion current;

    private final WeakReference<Level> level;
    private final Vec3 eye;
    private final double distance;
    private final int size;
    private volatile Requests pending;
    private volatile Result result;

    private record Requests(long frame, Set<AABB> boxes) {}
    private record Result(long time, Set<AABB> hidden) {}

    private Occlusion(Level level, Vec3 eye, int range, int size) {
        this.level = new WeakReference<>(level);
        this.eye = eye;
        this.distance = (double) range * range;
        this.size = size;
    }

    static void install() {
        if (!installed) {
            Hooks.register();
            installed = true;
        }
    }

    static void invalidate() {
        current = null;
    }

    static Occlusion begin(Level level, Frustum frustum) {
        if (!installed || frustum == null || ShaderPacks.active()) return null;
        var client = Minecraft.getInstance();
        if (client.level != level || client.player == null || client.player.isSpectator()
                || Visibility.current(client) != frustum || Hooks.disabled()) {
            invalidate();
            return null;
        }
        var eye = Visibility.eye(client);
        var scene = current;
        if (scene == null || scene.level.get() != level || !scene.eye.equals(eye)) {
            scene = Hooks.create(level, eye);
            current = scene;
        }
        long frame = TextureResources.frame();
        if (scene.pending == null || scene.pending.frame != frame) {
            scene.pending = new Requests(frame, ConcurrentHashMap.newKeySet());
        }
        return scene;
    }

    boolean visible(AABB box) {
        if (box.getXsize() > size || box.getYsize() > size || box.getZsize() > size
                || box.distanceToSqr(eye) == 0 || box.getCenter().distanceToSqr(eye) >= distance) {
            return true;
        }
        pending.boxes.add(box);
        var answer = result;
        return current != this || answer == null || System.nanoTime() - answer.time > LIFETIME
                || !answer.hidden.contains(box);
    }

    private static final class Hooks {
        static void register() {
            EntityCullingAPIVersionless.getCULLING_EVENT().register(Hooks::cull);
        }

        static boolean disabled() {
            return !EntityCullingAPIVersionless.isEnabled() || EntityCullingAPIVersionless.isRenderBypass()
                    || EntityCullingModBase.instance == null || EntityCullingModBase.instance.config == null;
        }

        static Occlusion create(Level level, Vec3 eye) {
            var config = EntityCullingModBase.instance.config;
            return new Occlusion(level, eye, config.tracingDistance, config.hitboxLimit);
        }

        static void cull(CullingProvider provider) {
            var scene = current;
            if (scene == null || disabled()) return;
            var requests = scene.pending;
            if (requests == null || requests.frame != TextureResources.frame()) return;
            var low = new Vec3d(0, 0, 0);
            var high = new Vec3d(0, 0, 0);
            var hidden = new HashSet<AABB>();
            for (var box : requests.boxes) {
                if (scene != current) return;
                low.set(box.minX, box.minY, box.minZ);
                high.set(box.maxX, box.maxY, box.maxZ);
                if (!provider.isAABBVisible(low, high)) hidden.add(box);
            }
            scene.result = new Result(System.nanoTime(), hidden);
        }
    }
}
