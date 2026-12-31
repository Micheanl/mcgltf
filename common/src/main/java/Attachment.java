package github.micheanl.mcgltf;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.Objects;
import net.minecraft.client.model.geom.ModelPart;
import org.joml.Matrix4f;

public record Attachment(ModelRenderer renderer, ModelInstance instance, Anchor anchor) {
    @FunctionalInterface
    public interface Anchor {
        boolean apply(PoseStack poses);

        default void drive(Pose pose, int node, PoseStack modelSpace) {
            modelSpace.pushPose();
            try {
                if (apply(modelSpace)) pose.follow(node, modelSpace.last().pose());
                else pose.visible(node, false);
            } finally {
                modelSpace.popPose();
            }
        }

        default Anchor then(Anchor next) {
            return poses -> apply(poses) && next.apply(poses);
        }

        static Anchor node(ModelInstance instance, int node) {
            return node(instance, node, 0);
        }

        static Anchor node(ModelInstance instance, int node, int placement) {
            Objects.checkIndex(node, instance.model().nodes().size());
            Objects.checkIndex(placement, instance.placementCount());
            return poses -> {
                var transform = new Matrix4f();
                if (!instance.socket(node, placement, transform)) return false;
                poses.mulPose(transform);
                return true;
            };
        }

        static Anchor part(ModelPart part) {
            return poses -> {
                if (!part.visible) return false;
                part.translateAndRotate(poses);
                return true;
            };
        }
    }

    public Attachment {
        Objects.requireNonNull(renderer);
        Objects.requireNonNull(instance);
        Objects.requireNonNull(anchor);
    }

    public void render(RenderContext context) {
        var poses = context.poses();
        poses.pushPose();
        try {
            if (anchor.apply(poses)) renderer.render(instance, context);
        } finally {
            poses.popPose();
        }
    }
}
