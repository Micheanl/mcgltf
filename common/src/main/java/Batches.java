package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.world.level.Level;
import org.joml.Matrix4d;
import org.joml.Matrix4f;

public final class Batches implements AutoCloseable {
    private record Key(ModelRenderer renderer, int scene, int variant, int colors, int overlay, Object destination,
                       String source, String asset, String view, Appearances.Result mode) {}

    private static final class Group implements AutoCloseable {
        private final Model model;
        private final Key key;
        private final Matrix4f rest;
        private final ArrayList<Matrix4f> positions = new ArrayList<>();
        private final Matrix4d origin = new Matrix4d();
        private final Matrix4d relative = new Matrix4d();
        private final Matrix4d local = new Matrix4d();
        private final Matrix4f transform = new Matrix4f();
        private ModelInstance combined;
        private RenderContext context;
        private int count;
        private long lastFrame = -1;

        Group(Key key, Model model) {
            this.key = key;
            this.model = model;
            combined = allocate(1);
            rest = combined.transform(0, 0, new Matrix4f()).invertAffine();
        }

        private ModelInstance allocate(int count) {
            var instance = model.instantiate(key.scene, count);
            try {
                instance.selectVariant(key.variant);
                instance.selectColors(key.colors);
                return instance;
            } catch (RuntimeException | Error e) {
                instance.close();
                throw e;
            }
        }

        boolean add(ModelInstance instance, RenderContext input, WorldSpace space) {
            if (count == 0 && lastFrame == TextureResources.frame()) return false;
            if (!combined.isMeshVisible(instance.batches.getFirst().node())) return false;
            if (!rest.isFinite() || !combined.surfaces.equals(instance.surfaces)) return false;
            for (int i = 0; i < instance.batchCount(); i++) {
                if (instance.materialIndex(i) != combined.materialIndex(i)) return false;
            }
            var world = space.transform();
            if (count == 0) {
                origin.translation(world.m30(), world.m31(), world.m32());
                origin.invertAffine(relative);
            }
            if (count == positions.size()) positions.add(new Matrix4f());
            var placement = positions.get(count).set(relative.mul(world, local));
            var pose = input.poses().last().pose();
            if (count == 0) {
                if (placement.determinant3x3() == 0) return false;
                var base = new PoseStack();
                base.mulPose(pose.mul(placement.invertAffine(transform), new Matrix4f()));
                context = input.at(base, input.light(), input.overlay());
            } else {
                context.poses().last().pose().mul(placement, transform);
                float accuracy = Math.ulp(Math.max(1, Math.max(Math.abs(pose.m30()),
                        Math.max(Math.abs(pose.m31()), Math.abs(pose.m32())))));
                if (!transform.equals(pose, 8 * accuracy)) return false;
            }
            placement.mul(instance.transform(0, 0, transform)).mul(rest);
            if (!placement.isAffine() || !placement.isFinite()) return false;
            count++;
            lastFrame = TextureResources.frame();
            return true;
        }

        void flush(Level level) {
            if (count == 0 || model.isClosed()) return;
            if (combined.placementCount() != count) {
                var next = allocate(count);
                combined.close();
                combined = next;
            }
            combined.setPlacements(0, positions.size() == count ? positions : positions.subList(0, count));
            var previous = Recording.enter(key.source, key.asset, key.view, key.mode, this, Map.of(), WorldSpace.at(level, origin));
            try {
                key.renderer.renderWorld(combined, context, level, origin);
            } finally {
                Recording.leave(previous);
            }
        }

        void clear() {
            count = 0;
            context = null;
        }

        @Override public void close() { combined.close(); }
    }

    private final Map<Key, Group> groups = new LinkedHashMap<>();
    private long frame = -1;
    private Level level;

    public void begin(Level level) {
        RenderSystem.assertOnRenderThread();
        if (this.level != null) {
            if (collecting()) flush();
            else close();
        }
        this.level = java.util.Objects.requireNonNull(level);
        frame = TextureResources.frame();
        groups.values().removeIf(group -> {
            if (group.lastFrame + 1 >= frame && !group.model.isClosed()) return false;
            group.close();
            return true;
        });
    }

    public boolean collecting() { return level != null && frame == TextureResources.frame(); }

    boolean collect(ModelLibrary.Actor actor, RenderContext context, WorldSpace space, Scene.Subject subject,
                    Appearances.Result mode) {
        if (!collecting() || space == null || level != space.level() || ShaderPacks.active()) {
            return false;
        }
        var source = actor.instance();
        if (source.dynamicBytes != 0 || source.batchCount() == 0 || source.placements != source.batchCount()
                || !source.model().lights().isEmpty()) return false;
        int root = source.batches.getFirst().node();
        if (!source.isMeshVisible(root)) return false;
        for (var part : source.batches) {
            if (part.node() != root || source.surface(part.material()).blended()) return false;
        }
        var key = new Key(actor.renderer(), source.scene(), source.variant(), source.colorSet(), context.overlay(),
                context.destination(), subject.source(), subject.asset(), subject.view(), mode);
        return groups.computeIfAbsent(key, id -> new Group(id, source.model())).add(source, context, space);
    }

    public void flush() {
        RenderSystem.assertOnRenderThread();
        if (!collecting()) throw new IllegalStateException("Batch must finish in its original frame");
        try {
            for (var group : groups.values()) group.flush(level);
        } finally {
            for (var group : groups.values()) group.clear();
            level = null;
        }
    }

    @Override
    public void close() {
        level = null;
        PunctualLights.release(groups.values(), Group::close);
        groups.clear();
    }
}
