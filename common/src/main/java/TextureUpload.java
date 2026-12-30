package github.micheanl.mcgltf;

import com.mojang.blaze3d.platform.NativeImage;
import github.micheanl.mcgltf.resources.Identifiers;
import java.nio.ByteBuffer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;

final class TextureUpload {
    private TextureUpload() {}

    static void register(TextureManager manager, String path, int width, int height, ByteBuffer pixels) {
        var image = new NativeImage(width, height, false);
        try {
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    image.setPixelRGBA(x, y, pixels.getInt((y * width + x) * 4));
                }
            }
            manager.register(Identifiers.create(path), new DynamicTexture(image));
        } catch (RuntimeException | Error e) {
            image.close();
            throw e;
        }
    }
}
