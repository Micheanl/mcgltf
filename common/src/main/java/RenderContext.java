package github.micheanl.mcgltf;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;

public record RenderContext(PoseStack poses, MultiBufferSource buffers, int light, int overlay) {
    void submit(RenderLayers layers, ModelRenderer.Draw draw) {
        draw.emit(poses.last(), buffers.getBuffer(layers.select(draw)));
    }

    boolean deferred() {
        return false;
    }
}
