package github.micheanl.mcgltf;

import github.micheanl.mcgltf.mixin.LayerFactory;
import github.micheanl.mcgltf.mixin.LayerState;
import github.micheanl.mcgltf.resources.Identifiers;
import java.util.function.BooleanSupplier;
import net.minecraft.client.renderer.RenderType;

record DeformedLayer(RenderType type) {
    static final BooleanSupplier OIT = () -> false;

    static DeformedLayer create(LayerTextures inputs) {
        var texture = Identifiers.create(inputs.color());
        var source = inputs.cull() ? RenderType.entityCutout(texture) : RenderType.entityCutoutNoCull(texture);
        // Vanilla interns entity layers by texture. The unique pose ID keeps the original layer untouched.
        var id = Identifiers.create(inputs.program().path() + "/" + inputs.pose() + "/" + inputs.geometry());
        var layer = inputs.cull() ? RenderType.entityCutout(id) : RenderType.entityCutoutNoCull(id);
        var binding = new PoseTextures(inputs, source::setupRenderState, source::clearRenderState);
        var state = (LayerState) layer;
        state.setLayerSetup(binding::setup);
        state.setLayerClear(binding::clear);
        var pipeline = (LayerFactory) layer;
        pipeline.setPipeline(PosePipeline.from(((LayerFactory) source).getPipeline(), inputs.program()));
        return new DeformedLayer(layer);
    }
}
