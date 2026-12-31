package github.micheanl.mcgltf;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

public final class Retargeting {
    public record Transform(float x, float y, float z, float pitch, float yaw, float roll,
                            float scaleX, float scaleY, float scaleZ) {}

    public static Optional<Transform> local(PoseSnapshot frame, int node, float pitch, float yaw, float roll,
                                            float unitsPerBlock) {
        if (!(unitsPerBlock > 0) || !Float.isFinite(unitsPerBlock)) throw new IllegalArgumentException("Invalid model scale");
        if (!frame.isVisible(node)) return Optional.empty();
        var rig = frame.rig();
        int parent = rig.model().nodes().get(node).parent();
        var matrix = new Matrix4f();
        if (parent >= 0 && frame.nodeTransform(parent, matrix).determinant3x3() == 0) return Optional.empty();
        frame.localTransform(node, matrix);
        var rest = rig.rest(node, new Matrix4f());
        if (!(matrix.determinant3x3() > 0) || !(rest.determinant3x3() > 0)) return Optional.empty();
        var position = matrix.getTranslation(new Vector3f()).sub(rest.m30(), rest.m31(), rest.m32()).mul(unitsPerBlock);
        var scale = matrix.getScale(new Vector3f()).div(rest.getScale(new Vector3f()));
        var delta = rotation(rest).conjugate().mul(rotation(matrix));
        var angles = new Quaternionf().rotationZYX(roll, yaw, pitch).mul(delta).normalize().getEulerAnglesZYX(new Vector3f());
        if (!position.isFinite() || !angles.isFinite() || !scale.isFinite()) return Optional.empty();
        return Optional.of(new Transform(position.x, position.y, position.z, angles.x, angles.y, angles.z,
                scale.x, scale.y, scale.z));
    }

    private record Joint(int source, int target, Quaternionf restInverse, Quaternionf basis) {}

    private final Rig source;
    private final Rig target;
    private final Joint[] joints;

    public Retargeting(Rig source, Rig target, Map<Integer, Integer> nodes) {
        this.source = source;
        this.target = target;
        var mapped = new ArrayList<Joint>(nodes.size());
        var occupied = new HashSet<Integer>();
        for (var entry : nodes.entrySet()) {
            int from = entry.getKey();
            int to = entry.getValue();
            if (!occupied.add(to)) throw new IllegalArgumentException("Duplicate target joint " + to);
            var rest = rotation(source.rest(from, new Matrix4f())).conjugate();
            var basis = orientation(target, to).conjugate().mul(orientation(source, from)).normalize();
            mapped.add(new Joint(from, to, rest, basis));
        }
        joints = mapped.toArray(Joint[]::new);
    }

    private static Quaternionf rotation(Matrix4f matrix) {
        if (!(matrix.determinant3x3() > 0)) {
            throw new IllegalArgumentException("Retargeting requires an invertible, right-handed joint basis");
        }
        return matrix.getUnnormalizedRotation(new Quaternionf()).normalize();
    }

    private static Quaternionf orientation(Rig rig, int node) {
        var orientation = new Quaternionf();
        var matrix = new Matrix4f();
        for (int id = node; id >= 0; id = rig.model().nodes().get(id).parent()) {
            orientation.premul(rotation(rig.rest(id, matrix)));
        }
        return orientation.normalize();
    }

    public void apply(PoseSnapshot frame, Pose destination, float weight) {
        if (frame.rig() != source || destination.model().rig() != target) {
            throw new IllegalArgumentException("Unexpected source or destination rig");
        }
        if (!(weight >= 0 && weight <= 1)) throw new IllegalArgumentException("Invalid retargeting weight");
        if (weight == 0) return;
        var local = new Matrix4f();
        var delta = new Quaternionf();
        var correction = new Quaternionf();
        for (var joint : joints) {
            if (!frame.isVisible(joint.source)) continue;
            frame.localTransform(joint.source, local);
            if (!(local.determinant3x3() > 0)) continue;
            local.getUnnormalizedRotation(delta).normalize().premul(joint.restInverse);
            delta.premul(joint.basis).mul(correction.set(joint.basis).conjugate()).normalize();
            destination.rotate(joint.target, correction.identity().slerp(delta, weight));
        }
    }

    public Vector3f rootMotion(PoseSnapshot frame, int root, Vector3f destination) {
        if (frame.rig() != source || source.model().nodes().get(root).parent() >= 0) {
            throw new IllegalArgumentException("Expected a root node in the source rig");
        }
        var local = frame.nodeTransform(root, new Matrix4f());
        local.getTranslation(destination);
        source.rest(root, local);
        return destination.sub(local.m30(), local.m31(), local.m32());
    }
}
