package github.micheanl.mcgltf;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import github.micheanl.mcgltf.resources.Identifiers;
import java.nio.file.Path;
import java.util.Objects;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.jspecify.annotations.NullMarked;

@NullMarked
record SceneImage(RenderTarget target, boolean depth) implements TextureProvider<SceneImage, TextureResources>,
        TextureProvider.IntermediaryResources {
    static void register(TextureManager manager, String path, RenderTarget target, boolean depth) {
        manager.registerProvider(Identifiers.create(path), new SceneImage(target, depth));
    }

    @Override
    public SceneImage prepareState(ResourceManager resources, Identifier id) { return this; }

    @Override
    public SceneImage missingState() { return this; }

    @Override
    public TextureResources createTexture(SceneImage state, Identifier id) {
        var texture = depth ? target.getDepthTexture() : target.getColorTexture();
        var view = depth ? target.getDepthTextureView() : target.getColorTextureView();
        var sampler = RenderSystem.getSamplerCache().getClampToEdge(ShaderLayout.FILTER);
        return new TextureResources(Objects.requireNonNull(texture), Objects.requireNonNull(view), sampler);
    }

    // The render target owns the texture and its view across resource reloads.
    @Override public void releaseTexture(TextureResources resources) {}
    @Override public void close() {}

    @Override
    public void dumpContents(Identifier id, Path path, TextureResources resources) {
        resources.dumpContents(id, path);
    }
}
