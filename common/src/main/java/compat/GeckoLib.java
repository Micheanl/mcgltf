package github.micheanl.mcgltf.compat;

import github.micheanl.mcgltf.Attachment.Anchor;
import github.micheanl.mcgltf.PoseSnapshot;
import github.micheanl.mcgltf.Retargeting;
import java.util.ArrayDeque;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.util.RenderUtil;

public final class GeckoLib {
    private GeckoLib() {}

    public static boolean apply(PoseSnapshot frame, int node, GeoBone bone, float unitsPerBlock) {
        var rest = bone.getInitialSnapshot();
        if (rest == null) return false;
        var value = Retargeting.local(frame, node, rest.getRotX(), rest.getRotY(), rest.getRotZ(), unitsPerBlock).orElse(null);
        bone.setHidden(!frame.isMeshVisible(node));
        bone.setChildrenHidden(!frame.isVisible(node));
        if (value == null) return false;
        bone.setPosX(rest.getOffsetX() - value.x());
        bone.setPosY(rest.getOffsetY() + value.y());
        bone.setPosZ(rest.getOffsetZ() + value.z());
        bone.setRotX(value.pitch());
        bone.setRotY(value.yaw());
        bone.setRotZ(value.roll());
        bone.setScaleX(rest.getScaleX() * value.scaleX());
        bone.setScaleY(rest.getScaleY() * value.scaleY());
        bone.setScaleZ(rest.getScaleZ() * value.scaleZ());
        return true;
    }

    public static Anchor bone(GeoBone bone) {
        var path = new ArrayDeque<GeoBone>();
        for (var node = bone; node != null; node = node.getParent()) path.addFirst(node);
        var chain = path.toArray(GeoBone[]::new);
        return poses -> {
            for (var node : chain) {
                if (node == bone ? node.isHidden() : node.isHidingChildren()) return false;
                RenderUtil.prepMatrixForBone(poses, node);
            }
            RenderUtil.translateToPivotPoint(poses, bone);
            return true;
        };
    }
}
