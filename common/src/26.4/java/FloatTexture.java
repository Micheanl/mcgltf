package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import github.micheanl.mcgltf.resources.Identifiers;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class FloatTexture implements TextureProvider<FloatTexture.Pixels, TextureResources> {
    static final int PIXELS_PER_VECTOR = 1;

    record Pixels(ByteBuffer bytes, int width, int height) implements TextureProvider.IntermediaryResources {
        @Override
        public void close() {}
    }

    private final TextureManager manager;
    private final Pixels pixels;
    private final Identifier id;

    FloatTexture(TextureManager manager, String path, ByteBuffer data, int width, int height) {
        this.manager = manager;
        id = Identifiers.create(path);
        pixels = new Pixels(data, width, height);
        manager.registerProvider(id, this);
    }

    void update() {
        var handle = manager.getTexture(id);
        if (handle instanceof TextureResources resources) {
            upload(resources.texture(), pixels);
        }
    }

    @Override
    public Pixels prepareState(ResourceManager resources, Identifier id) {
        return pixels;
    }

    @Override
    public Pixels missingState() {
        return pixels;
    }

    private static void upload(GpuTexture texture, Pixels pixels) {
        RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, pixels.bytes().duplicate(),
                0, 0, 0, 0, pixels.width(), pixels.height());
    }

    @Override
    public TextureResources createTexture(Pixels pixels, Identifier id) {
        var device = RenderSystem.getDevice();
        var texture = device.createTexture(id::toString, GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                GpuFormat.RGBA32_FLOAT, pixels.width(), pixels.height(), 1, 1);
        try {
            upload(texture, pixels);
            var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
            return new TextureResources(texture, device.createTextureView(texture), sampler);
        } catch (RuntimeException | Error e) {
            texture.close();
            throw e;
        }
    }

    @Override
    public void releaseTexture(TextureResources resources) {
        resources.close();
    }

    @Override
    public void dumpContents(Identifier id, Path path, TextureResources resources) {
        resources.dumpContents(id, path);
    }
}
