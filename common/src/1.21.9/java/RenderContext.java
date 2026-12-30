package github.micheanl.mcgltf;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;

public record RenderContext(PoseStack poses, SubmitNodeCollector collector, int light, int overlay) {
    void submit(RenderLayers layers, ModelRenderer.Draw draw) {
        collector.submitCustomGeometry(poses, layers.select(draw), draw::emit);
    }

    boolean deferred() {
        return true;
    }
}
