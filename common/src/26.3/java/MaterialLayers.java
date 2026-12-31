package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;

final class MaterialLayers {
    private MaterialLayers() {}

    static void submit(List<ModelRenderer.Draw> draws) {
        var storage = new SubmitNodeStorage();
        var context = new RenderContext(new PoseStack(), storage, 0, 0);
        draws.forEach(context::submit);
        var renderer = Minecraft.getInstance().gameRenderer;
        var target = renderer.mainRenderTarget();
        try (var frame = renderer.featureRenderDispatcher().prepareFrame(storage)) {
            if (frame.isEmpty()) return;
            var encoder = RenderSystem.getDevice().createCommandEncoder();
            try (var pass = encoder.createRenderPass(() -> "glTF materials", target.getColorTextureView(),
                    Optional.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
                RenderSystem.bindDefaultUniforms(pass);
                FeatureRenderDispatcher.renderAllFeatures(pass, frame);
            }
        }
    }
}
