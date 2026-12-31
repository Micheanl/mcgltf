package github.micheanl.mcgltf;

import github.micheanl.mcgltf.resources.Identifiers;
import java.util.function.BooleanSupplier;
import net.minecraft.client.renderer.RenderType;

record DeformedLayer(RenderType type) {
    static final BooleanSupplier OIT = () -> false;

    static DeformedLayer create(LayerTextures inputs) {
        var texture = Identifiers.create(inputs.color());
        var source = inputs.cull() ? RenderType.entityCutout(texture) : RenderType.entityCutoutNoCull(texture);
        var binding = new PoseTextures(inputs, () -> {
            source.setupRenderState();
            PosePipeline.use(inputs.program());
        }, source::clearRenderState);
        var layer = new RenderType("deformed_entity", source.format(), source.mode(), source.bufferSize(),
                source.affectsCrumbling(), source.sortOnUpload(), binding::setup, binding::clear) {};
        return new DeformedLayer(layer);
    }
}
