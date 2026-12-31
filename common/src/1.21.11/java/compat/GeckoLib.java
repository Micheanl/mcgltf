package github.micheanl.mcgltf.compat;

import github.micheanl.mcgltf.Attachment.Anchor;
import github.micheanl.mcgltf.PoseSnapshot;
import github.micheanl.mcgltf.Retargeting;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import org.joml.Matrix4f;
import software.bernie.geckolib.animation.state.BoneSnapshot;
import software.bernie.geckolib.cache.model.GeoBone;
import software.bernie.geckolib.renderer.base.BoneSnapshots;
import software.bernie.geckolib.util.RenderUtil;

public final class GeckoLib {
    private GeckoLib() {}

    public static boolean apply(PoseSnapshot frame, int node, BoneSnapshot target, float unitsPerBlock) {
        var bone = target.getBone();
        var value = Retargeting.local(frame, node, bone.baseRotX(), bone.baseRotY(), bone.baseRotZ(), unitsPerBlock).orElse(null);
        target.skipRender(!frame.isMeshVisible(node)).skipChildrenRender(!frame.isVisible(node));
        if (value == null) return false;
        target.setTranslation(-value.x(), value.y(), value.z());
        target.setRotation(value.pitch() - bone.baseRotX(), value.yaw() - bone.baseRotY(), value.roll() - bone.baseRotZ());
        target.setScale(value.scaleX(), value.scaleY(), value.scaleZ());
        return true;
    }

    public static Anchor bone(GeoBone bone) {
        return animated(bone, name -> Optional.empty());
    }

    public static Anchor bone(GeoBone bone, BoneSnapshots snapshots) {
        return animated(bone, snapshots::get);
    }

    public static Anchor animated(GeoBone bone, Function<String, Optional<BoneSnapshot>> snapshots) {
        Objects.requireNonNull(bone);
        Objects.requireNonNull(snapshots);
        var path = new ArrayDeque<GeoBone>();
        for (var node = bone; node != null; node = node.parent()) path.addFirst(node);
        var chain = path.toArray(GeoBone[]::new);
        return poses -> {
            for (var node : chain) {
                var snapshot = snapshots.apply(node.name()).orElse(node.frameSnapshot);
                if (snapshot != null && (node == bone ? snapshot.isHidden() : snapshot.areChildrenHidden())) {
                    return false;
                }
                if (snapshot == null || snapshot == node.frameSnapshot) {
                    RenderUtil.prepMatrixForBone(poses, node);
                } else {
                    snapshot.translate(poses);
                    node.translateToPivotPoint(poses);
                    poses.mulPose(new Matrix4f().rotationZYX(node.baseRotZ() + snapshot.getRotZ(),
                            node.baseRotY() + snapshot.getRotY(), node.baseRotX() + snapshot.getRotX()));
                    snapshot.scale(poses);
                    node.translateAwayFromPivotPoint(poses);
                }
            }
            bone.translateToPivotPoint(poses);
            return true;
        };
    }
}
