package github.micheanl.mcgltf;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import org.jetbrains.annotations.NotNull;

public record RenderContext(PoseStack poses, SubmitNodeCollector collector, int light, int overlay) {
    record Submission(ModelRenderer.Draw draw) implements SubmitNodeCollector.CustomGeometryRenderer {
        @Override
        public void render(@NotNull PoseStack.Pose pose, @NotNull VertexConsumer target) {
            draw.emit(pose, target);
        }
    }

    public RenderContext withLight(int value) {
        return value == light ? this : new RenderContext(poses, collector, value, overlay);
    }

    void submit(ModelRenderer.Draw draw) {
        var layers = draw.texture().use();
        var type = draw.pose() != null ? draw.pose().layer().type() : switch (draw.pass()) {
            case OPAQUE -> layers.solid();
            case TWO_SIDED -> layers.doubleSided();
            case BLENDED -> layers.translucent();
            case UNLIT -> layers.emissive();
            case EMISSION -> layers.additive();
        };
        var stack = draw.pose() == null ? poses : draw.pose().origin();
        collector.submitCustomGeometry(stack, type, new Submission(draw));
    }
}
