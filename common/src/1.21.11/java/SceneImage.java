package github.micheanl.mcgltf;

import com.mojang.blaze3d.pipeline.RenderTarget;
import github.micheanl.mcgltf.resources.Identifiers;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureManager;

final class SceneImage extends AbstractTexture {
    private SceneImage(RenderTarget target, boolean depth) {
        texture = depth ? target.getDepthTexture() : target.getColorTexture();
        textureView = depth ? target.getDepthTextureView() : target.getColorTextureView();
    }

    static void register(TextureManager manager, String path, RenderTarget target, boolean depth) {
        manager.register(Identifiers.create(path), new SceneImage(target, depth));
    }

    @Override
    public void close() {
        // Both handles are borrowed from the render target.
        textureView = null;
        texture = null;
    }
}
