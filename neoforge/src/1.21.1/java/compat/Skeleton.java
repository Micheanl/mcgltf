package github.micheanl.mcgltf.neoforge.compat;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.client.model.BedrockGunModel;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import com.tacz.guns.compat.iris.IrisCompat;
import github.micheanl.mcgltf.Appearances;
import github.micheanl.mcgltf.Model;
import github.micheanl.mcgltf.MeshBuffer;
import github.micheanl.mcgltf.Pose;
import github.micheanl.mcgltf.RenderContext;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

public final class Skeleton implements AutoCloseable {
    static final String SOURCE = "tacz";
    private static final ThreadLocal<Skeleton> CURRENT = new ThreadLocal<>();
    private final BedrockGunModel model;
    private final Matrix4f inverse = new Matrix4f();
    private final Map<String, Part> parts = new HashMap<>();
    private long revision;
    private Skeleton previous;

    private static final class Part {
        final ArrayList<Matrix4f> placements = new ArrayList<>(1);
        long revision;
        int count;

        void add(long version, Matrix4fc inverse, Matrix4fc matrix) {
            if (revision != version) {
                revision = version;
                count = 0;
            }
            if (count == placements.size()) placements.add(new Matrix4f());
            inverse.mulAffine(matrix, placements.get(count++));
        }
    }

    private record Joint(int node, String source, int occurrence, boolean mesh) {}

    public Skeleton(BedrockGunModel model) {
        this.model = model;
    }

    public Skeleton begin(PoseStack stack) {
        var active = CURRENT.get();
        if (active == this || previous != null) return new Skeleton(model).begin(stack);
        stack.last().pose().invertAffine(inverse);
        revision++;
        previous = active;
        CURRENT.set(this);
        return this;
    }

    public static void capture(BedrockPart part, PoseStack.Pose pose) {
        var active = CURRENT.get();
        if (active == null || active.model.getNode(part.name) != part) return;
        active.parts.computeIfAbsent(part.name, ignored -> new Part()).add(active.revision, active.inverse, pose.pose());
    }

    public void submit(ItemStack stack, ItemDisplayContext view, RenderContext context) {
        if (!inverse.isFinite()) return;
        Guns.submit(stack, view, MeshBuffer.indexed(context));
        if (view.firstPerson() && !IrisCompat.endBatch(context.buffers())
                && context.buffers() instanceof MultiBufferSource.BufferSource buffers) {
            buffers.endLastBatch();
        }
    }

    static Appearances.Animator<Guns.State> bind(Model model, JsonObject profile) {
        if (!SOURCE.equals(GsonHelper.getAsString(profile, "skeleton", ""))) return null;
        var aliases = GsonHelper.getAsJsonObject(profile, "bones", new JsonObject());
        int scene = GsonHelper.getAsInt(profile, "scene", model.defaultScene());
        if (scene < 0) scene = model.defaultScene();
        var roots = Set.copyOf(model.scenes().get(scene).roots());
        var selected = new ArrayList<Joint>();
        for (int i = 0; i < model.nodes().size(); i++) {
            var node = model.nodes().get(i);
            int root = i;
            while (model.nodes().get(root).parent() >= 0) root = model.nodes().get(root).parent();
            if (!roots.contains(root)) continue;
            var alias = aliases.getAsJsonObject(node.name());
            var source = alias == null ? node.name() : GsonHelper.getAsString(alias, "source");
            int occurrence = alias == null ? 0 : GsonHelper.getAsInt(alias, "occurrence", 0);
            if (occurrence < 0) throw new IllegalArgumentException("Negative bone occurrence");
            selected.add(new Joint(i, source, occurrence, node.mesh() >= 0));
        }
        var joints = selected.toArray(Joint[]::new);
        return (state, pose) -> {
            var skeleton = CURRENT.get();
            return skeleton != null && skeleton.apply(joints, pose);
        };
    }

    private boolean apply(Joint[] joints, Pose pose) {
        boolean visible = false;
        for (var joint : joints) {
            var part = parts.get(joint.source);
            if (part == null || part.revision != revision || joint.occurrence >= part.count) {
                if (joint.mesh) pose.visible(joint.node, false);
                continue;
            }
            var matrix = part.placements.get(joint.occurrence);
            if (!matrix.isFinite() || matrix.determinant3x3() == 0) {
                pose.visible(joint.node, false);
                continue;
            }
            pose.world(joint.node, matrix);
            visible |= joint.mesh;
        }
        return visible;
    }

    @Override
    public void close() {
        if (previous == null) CURRENT.remove();
        else CURRENT.set(previous);
        previous = null;
    }
}
