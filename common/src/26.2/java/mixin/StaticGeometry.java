package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.Integrations;
import github.micheanl.mcgltf.MeshBuffer;
import java.util.List;
import net.minecraft.client.renderer.feature.CustomFeatureRenderer;
import net.minecraft.client.renderer.feature.FeatureFrameContext;
import net.minecraft.client.renderer.feature.RenderTypeFeatureRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CustomFeatureRenderer.class)
abstract class StaticGeometry extends RenderTypeFeatureRenderer<CustomFeatureRenderer.Submit> {
    @Inject(method = "buildGroup", at = @At("HEAD"), cancellable = true)
    private void submitMesh(FeatureFrameContext context, List<CustomFeatureRenderer.Submit> submits, CallbackInfo info) {
        if (submits.size() == 1 && MeshBuffer.supports(submits.getFirst())) {
            var submit = submits.getFirst();
            if (Integrations.batching() && submit.renderType().sortOnUpload()) return;
            var target = getVertexBuilder(submit.renderType());
            MeshBuffer.submit(submit, target, (MeshBuffer.Staging) context.stagedVertexBuffer());
            info.cancel();
        }
    }
}
