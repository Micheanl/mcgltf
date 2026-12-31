package github.micheanl.mcgltf.compat;

import com.zigythebird.playeranim.util.RenderUtil;
import com.zigythebird.playeranimcore.animation.layered.IAnimation;
import com.zigythebird.playeranimcore.bones.PlayerAnimBone;
import github.micheanl.mcgltf.Attachment.Anchor;
import github.micheanl.mcgltf.PoseSnapshot;
import github.micheanl.mcgltf.Retargeting;

public final class PlayerAnimations {
    private PlayerAnimations() {}

    public static boolean apply(PoseSnapshot frame, int node, PlayerAnimBone target, float unitsPerBlock) {
        var value = Retargeting.local(frame, node, 0, 0, 0, unitsPerBlock).orElse(null);
        if (value == null) return false;
        target.position.set(value.x(), value.y(), value.z());
        target.rotation.set(value.pitch(), value.yaw(), value.roll());
        target.scale.set(value.scaleX(), value.scaleY(), value.scaleZ());
        return true;
    }

    public static Anchor bone(IAnimation animation, String name) {
        var bone = new PlayerAnimBone(name);
        return poses -> {
            if (animation.isActive()) {
                bone.setToInitialPose();
                animation.get3DTransform(bone);
                RenderUtil.translateMatrixToBone(poses, bone);
            }
            return true;
        };
    }
}
