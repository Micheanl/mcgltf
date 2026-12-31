package github.micheanl.mcgltf;

import com.mojang.blaze3d.pipeline.RenderTarget;
import github.micheanl.mcgltf.mixin.LayerFactory;
import github.micheanl.mcgltf.resources.Identifiers;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderSetup;

final class PoseTextures {
    private PoseTextures() {}

    static void attach(RenderTarget target) {
        var manager = Minecraft.getInstance().getTextureManager();
        SceneImage.register(manager, SceneBuffers.COLOR, target, false);
        try {
            SceneImage.register(manager, SceneBuffers.DEPTH, target, true);
        } catch (RuntimeException | Error error) {
            manager.release(Identifiers.create(SceneBuffers.COLOR));
            throw error;
        }
    }

    static void detach() {
        var manager = Minecraft.getInstance().getTextureManager();
        manager.release(Identifiers.create(SceneBuffers.COLOR));
        manager.release(Identifiers.create(SceneBuffers.DEPTH));
    }

    static DeformedLayer bind(RenderSetup.RenderSetupBuilder setup, LayerTextures textures) {
        setup.withTexture("Sampler0", Identifiers.create(textures.color()));
        var inputs = textures.inputs();
        var samplers = LayerTextures.samplers(textures.program());
        for (int i = 0; i < inputs.size(); i++) {
            setup.withTexture(samplers.get(i), Identifiers.parse(LayerTextures.location(inputs.get(i))));
        }
        setup.useOverlay().useLightmap().affectsCrumbling();
        return new DeformedLayer(LayerFactory.createLayer("deformed_entity", setup.createRenderSetup()));
    }
}
