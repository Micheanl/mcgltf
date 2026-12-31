package github.micheanl.mcgltf.compat;

import github.micheanl.mcgltf.Attachment.Anchor;
import github.micheanl.mcgltf.PoseSnapshot;
import java.util.ArrayDeque;
import org.figuramc.figura.math.matrix.FiguraMat4;
import org.figuramc.figura.model.FiguraModelPart;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

public final class Figura {
    private Figura() {}

    public static boolean apply(PoseSnapshot frame, int node, FiguraModelPart part, Matrix4fc bind, float unitsPerBlock) {
        if (!(unitsPerBlock > 0) || !Float.isFinite(unitsPerBlock)) throw new IllegalArgumentException("Invalid model scale");
        if (!frame.isVisible(node)) {
            part.setVisible(false);
            return false;
        }
        var rest = frame.rig().rest(node, new Matrix4f());
        if (rest.determinant3x3() == 0) return false;
        int parent = frame.rig().model().nodes().get(node).parent();
        var local = new Matrix4f();
        if (parent >= 0 && frame.nodeTransform(parent, local).determinant3x3() == 0) return false;
        var motion = rest.invertAffine().mul(frame.localTransform(node, local));
        motion.setTranslation(motion.m30() * unitsPerBlock, motion.m31() * unitsPerBlock, motion.m32() * unitsPerBlock);
        bind.mul(motion, local);
        if (!local.isFinite()) return false;
        part.setMatrix(FiguraMat4.of().set(local));
        part.setVisible(frame.isMeshVisible(node));
        return true;
    }

    public static Anchor part(FiguraModelPart part) {
        var path = new ArrayDeque<FiguraModelPart>();
        for (var node = part; node != null; node = node.getParent()) path.addFirst(node);
        var chain = path.toArray(FiguraModelPart[]::new);
        return poses -> {
            for (var bone : chain) {
                if (!bone.getVisible()) return false;
                poses.mulPose(bone.getPositionMatrix().toMatrix4f());
            }
            return true;
        };
    }

    public static boolean world(FiguraModelPart part, Matrix4f destination) {
        if (!part.getVisible()) return false;
        destination.set(part.partToWorldMatrix().toMatrix4f());
        return destination.isFinite();
    }
}
