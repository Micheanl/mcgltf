package github.micheanl.mcgltf;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;

public record RenderContext(PoseStack poses, MultiBufferSource buffers, int light, int overlay) {
    public RenderContext withLight(int value) {
        return value == light ? this : new RenderContext(poses, buffers, value, overlay);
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
        draw.emit(stack.last(), buffers.getBuffer(type));
    }
}
