package github.micheanl.mcgltf;

import java.util.function.BooleanSupplier;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;

record DeformedLayer(RenderType type) {
    static final BooleanSupplier OIT = () -> false;

    static DeformedLayer create(LayerTextures inputs) {
        var layers = RenderLayers.create(inputs.color());
        var base = inputs.cull() ? layers.solid() : layers.doubleSided();
        var setup = RenderSetup.builder(PosePipeline.from(base.pipeline(), inputs.program()));
        return PoseTextures.bind(setup, inputs);
    }
}
