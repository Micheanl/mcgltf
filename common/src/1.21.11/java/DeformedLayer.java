package github.micheanl.mcgltf;

import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;

record DeformedLayer(RenderType type) {
    static DeformedLayer create(String color, String geometry, String pose, boolean cull) {
        var layers = RenderLayers.create(color);
        var base = cull ? layers.solid() : layers.doubleSided();
        var setup = RenderSetup.builder(PosePipeline.from(base.pipeline()));
        return PoseTextures.bind(setup, color, geometry, pose);
    }
}
