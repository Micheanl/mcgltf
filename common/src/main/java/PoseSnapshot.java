package github.micheanl.mcgltf;

import java.nio.ByteBuffer;
import java.util.Objects;
import org.joml.Matrix4f;

public final class PoseSnapshot {
    private final Rig rig;
    private final long revision;
    private final float[] world;
    private final byte[] visible;
    private final float[] placements;

    PoseSnapshot(Rig rig, long revision, ByteBuffer world, ByteBuffer visible, ByteBuffer placements) {
        this.rig = rig;
        this.revision = revision;
        this.world = copy(world);
        this.visible = new byte[visible.remaining()];
        visible.get(0, this.visible);
        this.placements = copy(placements);
    }

    private static float[] copy(ByteBuffer source) {
        float[] values = new float[source.remaining() / Float.BYTES];
        source.asFloatBuffer().get(values);
        return values;
    }

    public Rig rig() { return rig; }
    public long revision() { return revision; }
    public boolean isMeshVisible(int node) { return visible[node] == 1; }
    public boolean isVisible(int node) { return visible[node] != 0; }

    public Matrix4f nodeTransform(int node, Matrix4f destination) {
        return destination.set(world, 16 * Objects.checkIndex(node, visible.length));
    }

    public Matrix4f localTransform(int node, Matrix4f destination) {
        int parent = rig.model().nodes().get(node).parent();
        if (parent < 0) return nodeTransform(node, destination);
        nodeTransform(parent, destination);
        if (destination.determinant3x3() == 0) throw new IllegalStateException("Singular parent transform");
        return destination.invertAffine().mul(nodeTransform(node, new Matrix4f()));
    }

    public Matrix4f socket(int node, int placement, Matrix4f destination) {
        int offset = 16 * Objects.checkIndex(placement, placements.length / 16);
        return destination.set(placements, offset).mul(nodeTransform(node, new Matrix4f()));
    }

    public Attachment.Anchor anchor(int node, int placement) {
        var transform = socket(node, placement, new Matrix4f());
        if (!isVisible(node)) return poses -> false;
        return poses -> {
            poses.mulPose(transform);
            return true;
        };
    }
}
