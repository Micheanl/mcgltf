package github.micheanl.mcgltf;

import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.pipeline.variant.EntityRenderPipelineVariant;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;

record DeformedLayer(RenderType type) {
    static final BooleanSupplier OIT = () -> Minecraft.getInstance().gameRenderer.useImprovedTransparency();

    static DeformedLayer create(LayerTextures inputs) {
        if (!inputs.oit()) {
            var variant = inputs.cull() ? EntityRenderPipelineVariant.CUTOUT_CULL : EntityRenderPipelineVariant.CUTOUT;
            var parent = RenderPipelines.entity(new RenderPipelines.EntityParameters(variant, null));
            return PoseTextures.bind(RenderSetup.nonOitBuilder(PosePipeline.from(parent, inputs.program())), inputs);
        }
        var variant = inputs.cull() ? EntityRenderPipelineVariant.TRANSLUCENT_CULL : EntityRenderPipelineVariant.TRANSLUCENT;
        var setup = RenderSetup.builder(stage -> {
            var parent = RenderPipelines.entity(new RenderPipelines.EntityParameters(variant, stage));
            return PosePipeline.from(parent, inputs.program());
        });
        setup.sortOnUpload();
        return PoseTextures.bind(setup, inputs);
    }
}
