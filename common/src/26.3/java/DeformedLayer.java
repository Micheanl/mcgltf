package github.micheanl.mcgltf;

import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.oit.OitPipelineSet;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;

record DeformedLayer(RenderType type) {
    static final BooleanSupplier OIT = () -> Minecraft.getInstance().gameRenderer.useImprovedTransparency();

    static DeformedLayer create(LayerTextures inputs) {
        if (!inputs.oit()) {
            var layers = RenderLayers.create(inputs.color());
            var source = inputs.cull() ? layers.solid() : layers.doubleSided();
            return PoseTextures.bind(RenderSetup.builder(PosePipeline.from(source.pipeline(), inputs.program())), inputs);
        }
        var base = inputs.cull() ? RenderPipelines.ENTITY_TRANSLUCENT_CULL : RenderPipelines.ENTITY_TRANSLUCENT;
        var stages = inputs.cull() ? RenderPipelines.OIT_ENTITY_CULL : RenderPipelines.OIT_ENTITY;
        var setup = RenderSetup.builder(PosePipeline.from(base, inputs.program()));
        setup.setOitPipelines(new OitPipelineSet(
                PosePipeline.from(stages.depthBoundsPipeline(), inputs.program()),
                PosePipeline.from(stages.transmittancePipeline(), inputs.program()),
                PosePipeline.from(stages.accumulatePipeline(), inputs.program())));
        setup.sortOnUpload();
        return PoseTextures.bind(setup, inputs);
    }
}
