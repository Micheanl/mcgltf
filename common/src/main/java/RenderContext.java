package github.micheanl.mcgltf;

import com.mojang.blaze3d.vertex.PoseStack;
import java.nio.ByteBuffer;
import net.minecraft.client.renderer.MultiBufferSource;

public record RenderContext(PoseStack poses, MultiBufferSource buffers, int light, int overlay) {
    interface IndexedSource extends MultiBufferSource {
        ModelRenderer.GeometryBuffer allocate();
    }
    // The consumer finishes while the instance still owns the locked pose.
    static ByteBuffer captureVertices(ByteBuffer source) {
        return source.asReadOnlyBuffer().order(source.order());
    }

    public RenderContext withLight(int value) {
        return value == light ? this : new RenderContext(poses, buffers, value, overlay);
    }

    Object destination() { return buffers; }

    RenderContext at(PoseStack stack, int packedLight, int packedOverlay) {
        return new RenderContext(stack, buffers, packedLight, packedOverlay);
    }

    void submit(ModelRenderer.Draw draw) {
        var texture = draw.texture();
        texture.retain();
        if (buffers instanceof IndexedSource source && draw.renderer().indexed(this, draw, source::allocate)) return;
        var type = draw.pose() != null ? draw.pose().layer().type() : switch (draw.pass()) {
            case OPAQUE -> texture.layers().solid();
            case TWO_SIDED -> texture.layers().doubleSided();
            case BLENDED -> texture.layers().translucent();
            case UNLIT -> texture.layers().emissive();
            case EMISSION -> texture.layers().additive();
        };
        var stack = draw.pose() == null ? poses : draw.pose().origin();
        draw.emit(stack.last(), buffers.getBuffer(type));
    }
}
