package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import github.micheanl.mcgltf.resources.Identifiers;
import java.nio.ByteBuffer;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureManager;

final class FloatTexture extends AbstractTexture {
    static final int PIXELS_PER_VECTOR = 1;
    private final ByteBuffer pixels;

    FloatTexture(TextureManager manager, String path, ByteBuffer data, int width, int height) {
        pixels = data;
        var device = RenderSystem.getDevice();
        texture = device.createTexture(path, ShaderLayout.USAGE, ShaderLayout.FORMAT, width, height, 1, 1);
        try {
            textureView = device.createTextureView(texture);
            sampler = RenderSystem.getSamplerCache().getClampToEdge(ShaderLayout.FILTER);
            update();
            manager.register(Identifiers.create(path), this);
        } catch (RuntimeException | Error e) {
            close();
            throw e;
        }
    }

    void transfer(MappableRingBuffer ring, int offset, ByteBuffer data) {
        var destination = getTexture();
        ShaderLayout.copy(ring.currentBuffer().slice(offset, data.capacity()), destination);
    }

    ByteBuffer writable() { return pixels; }

    void update() {
        ShaderLayout.upload(getTexture(), pixels);
    }
}
