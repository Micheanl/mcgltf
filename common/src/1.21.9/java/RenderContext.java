package github.micheanl.mcgltf;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;

public record RenderContext(PoseStack poses, SubmitNodeCollector collector, int light, int overlay) {
    record Submission(ModelRenderer.Draw draw) implements SubmitNodeCollector.CustomGeometryRenderer {
        @Override
        public void render(PoseStack.Pose pose, VertexConsumer target) {
            draw.emit(pose, target);
        }
    }

    void submit(ModelRenderer.Draw draw) {
        var layers = draw.texture().use();
        var type = switch (draw.pass()) {
            case OPAQUE -> layers.solid();
            case TWO_SIDED -> layers.doubleSided();
            case BLENDED -> layers.translucent();
            case UNLIT -> layers.emissive();
            case EMISSION -> layers.additive();
        };
        collector.submitCustomGeometry(poses, type, new Submission(draw));
    }
}
