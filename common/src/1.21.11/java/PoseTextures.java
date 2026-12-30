package github.micheanl.mcgltf;

import github.micheanl.mcgltf.mixin.LayerFactory;
import github.micheanl.mcgltf.resources.Identifiers;
import net.minecraft.client.renderer.rendertype.RenderSetup;

final class PoseTextures {
    private PoseTextures() {}

    static DeformedLayer bind(RenderSetup.RenderSetupBuilder setup, String color, String geometry, String pose) {
        setup.withTexture("Sampler0", Identifiers.create(color));
        setup.withTexture("Sampler3", Identifiers.create(geometry));
        setup.withTexture("Sampler4", Identifiers.create(pose));
        setup.useOverlay().useLightmap().affectsCrumbling();
        return new DeformedLayer(LayerFactory.createLayer("deformed_entity", setup.createRenderSetup()));
    }
}
