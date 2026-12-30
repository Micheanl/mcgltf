package github.micheanl.mcgltf;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;

public record RenderContext(PoseStack poses, MultiBufferSource buffers, int light, int overlay) {
    void submit(ModelRenderer.Draw draw) {
        var layers = draw.texture().use();
        var type = switch (draw.pass()) {
            case OPAQUE -> layers.solid();
            case TWO_SIDED -> layers.doubleSided();
            case BLENDED -> layers.translucent();
            case UNLIT -> layers.emissive();
            case EMISSION -> layers.additive();
        };
        draw.emit(poses.last(), buffers.getBuffer(type));
    }
}
