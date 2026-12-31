package github.micheanl.mcgltf.compat;

import dev.engine_room.flywheel.api.visualization.VisualizationContext;
import dev.engine_room.flywheel.lib.instance.TransformedInstance;
import github.micheanl.mcgltf.Attachment.Anchor;
import github.micheanl.mcgltf.ModelInstance;
import github.micheanl.mcgltf.ModelRenderer;
import github.micheanl.mcgltf.RenderContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;

public record Flywheel(VisualizationContext visualization, TransformedInstance parent) {
    public Anchor anchor() {
        return poses -> {
            if (!visible()) return false;
            poses.mulPose(parent.pose);
            return true;
        };
    }

    public Matrix4d modelToWorld(Matrix4d destination) {
        var origin = visualization.renderOrigin();
        return destination.translation(origin.getX(), origin.getY(), origin.getZ()).mul(parent.pose, destination);
    }

    public void renderWorld(ModelRenderer renderer, ModelInstance instance, RenderContext context,
                            Level level, Vec3 camera) {
        if (visible()) renderer.renderWorld(instance, context, level, camera, modelToWorld(new Matrix4d()));
    }

    private boolean visible() {
        return parent.handle().isVisible() && parent.alpha != 0;
    }
}
