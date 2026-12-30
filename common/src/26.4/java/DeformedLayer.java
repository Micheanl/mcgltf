package github.micheanl.mcgltf;

import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.pipeline.variant.EntityRenderPipelineVariant;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;

record DeformedLayer(RenderType type) {
    static DeformedLayer create(String color, String geometry, String pose, boolean cull) {
        var variant = cull ? EntityRenderPipelineVariant.CUTOUT_CULL : EntityRenderPipelineVariant.CUTOUT;
        var setup = RenderSetup.builder(stage -> {
            var parent = RenderPipelines.entity(new RenderPipelines.EntityParameters(variant, stage));
            return PosePipeline.from(parent);
        });
        return PoseTextures.bind(setup, color, geometry, pose);
    }
}
