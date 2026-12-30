package github.micheanl.mcgltf;

import github.micheanl.mcgltf.mixin.LayerFactory;
import github.micheanl.mcgltf.mixin.LayerState;
import github.micheanl.mcgltf.resources.Identifiers;
import net.minecraft.client.renderer.RenderType;

record DeformedLayer(RenderType type) {
    static DeformedLayer create(String color, String geometry, String pose, boolean cull) {
        var layers = RenderLayers.create(color);
        var source = cull ? layers.solid() : layers.doubleSided();
        // Vanilla interns entity layers by texture. The unique pose ID keeps the original layer untouched.
        var id = Identifiers.create(pose + "/" + geometry);
        var layer = cull ? RenderType.entityCutout(id) : RenderType.entityCutoutNoCull(id);
        var binding = new PoseTextures(source, geometry, pose);
        var state = (LayerState) layer;
        state.setLayerSetup(binding::setup);
        state.setLayerClear(binding::clear);
        var pipeline = (LayerFactory) layer;
        pipeline.setPipeline(PosePipeline.from(((LayerFactory) source).getPipeline()));
        return new DeformedLayer(layer);
    }
}
