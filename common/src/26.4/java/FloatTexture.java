package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTexture;
import github.micheanl.mcgltf.resources.Identifiers;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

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

    void transfer(MappableRingBuffer ring, int offset, ByteBuffer data) {
        pixels.bytes().put(0, data, 0, data.capacity());
        var destination = getTexture();
        if (destination == null) return;
        ShaderLayout.copy(ring.currentBuffer().slice(offset, data.capacity()), destination);
    }

    @Nullable GpuTexture getTexture() {
        var handle = manager.getTexture(id);
        return handle instanceof TextureResources resources ? resources.texture() : null;
    }

    ByteBuffer writable() { return pixels.bytes(); }

    void update() {
        var target = getTexture();
        if (target != null) {
            ShaderLayout.upload(target, pixels.bytes());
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

    @Override
    public TextureResources createTexture(Pixels pixels, Identifier id) {
        var device = RenderSystem.getDevice();
        var texture = device.createTexture(id::toString, ShaderLayout.USAGE, ShaderLayout.FORMAT, pixels.width(), pixels.height(), 1, 1);
        try {
            ShaderLayout.upload(texture, pixels.bytes());
            var sampler = RenderSystem.getSamplerCache().getClampToEdge(ShaderLayout.FILTER);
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
