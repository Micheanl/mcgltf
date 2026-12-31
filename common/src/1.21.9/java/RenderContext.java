package github.micheanl.mcgltf;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.nio.ByteBuffer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import org.jetbrains.annotations.NotNull;

public record RenderContext(PoseStack poses, SubmitNodeCollector collector, int light, int overlay) {
    // A queued submission can outlive its pose. Only the first reader of this batch needs a copy.
    static ByteBuffer captureVertices(ByteBuffer source) {
        int size = source.remaining();
        var copy = ByteBuffer.allocate(size).put(0, source, source.position(), size);
        Profiling.current().incrementCounter("mcgltf.snapshotBytes", size);
        return copy.asReadOnlyBuffer().order(source.order());
    }

    record Submission(ModelRenderer.Draw draw) implements SubmitNodeCollector.CustomGeometryRenderer {
        @Override
        public void render(@NotNull PoseStack.Pose pose, @NotNull VertexConsumer target) {
            draw.emit(pose, target);
        }
    }

    public RenderContext withLight(int value) {
        return value == light ? this : new RenderContext(poses, collector, value, overlay);
    }

    Object destination() { return collector; }

    RenderContext at(PoseStack stack, int packedLight, int packedOverlay) {
        return new RenderContext(stack, collector, packedLight, packedOverlay);
    }

    void submit(ModelRenderer.Draw draw) {
        var texture = draw.texture();
        texture.retain();
        var type = draw.pose() != null ? draw.pose().layer().type() : switch (draw.pass()) {
            case OPAQUE -> texture.layers().solid();
            case TWO_SIDED -> texture.layers().doubleSided();
            case BLENDED -> texture.layers().translucent();
            case UNLIT -> texture.layers().emissive();
            case EMISSION -> texture.layers().additive();
        };
        var stack = draw.pose() == null ? poses : draw.pose().origin();
        collector.submitCustomGeometry(stack, type, new Submission(draw));
    }
}
