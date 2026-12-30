package github.micheanl.mcgltf;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import github.micheanl.mcgltf.resources.Identifiers;
import java.nio.ByteBuffer;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureManager;

final class FloatTexture extends AbstractTexture {
    static final int PIXELS_PER_VECTOR = 1;
    private final ByteBuffer pixels;

    FloatTexture(TextureManager manager, String path, ByteBuffer data, int width, int height) {
        pixels = data;
        var device = RenderSystem.getDevice();
        texture = device.createTexture(path, GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                GpuFormat.RGBA32_FLOAT, width, height, 1, 1);
        try {
            textureView = device.createTextureView(texture);
            sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
            update();
            manager.register(Identifiers.create(path), this);
        } catch (RuntimeException | Error e) {
            close();
            throw e;
        }
    }

    void update() {
        var destination = texture;
        if (destination == null) {
            throw new IllegalStateException("The animation texture has been released");
        }
        RenderSystem.getDevice().createCommandEncoder().writeToTexture(destination, pixels.duplicate(),
                0, 0, 0, 0, destination.getWidth(0), destination.getHeight(0));
    }
}
