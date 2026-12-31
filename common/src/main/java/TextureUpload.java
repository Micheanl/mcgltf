package github.micheanl.mcgltf;

import com.mojang.blaze3d.platform.NativeImage;
import github.micheanl.mcgltf.mixin.ImagePixels;
import github.micheanl.mcgltf.resources.Identifiers;
import java.nio.ByteBuffer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

final class TextureUpload {
    private TextureUpload() {}

    static ByteBuffer pixels(@Nullable NativeImage image) {
        if (image == null) {
            throw new IllegalStateException("The animation texture has been released");
        }
        long address = pixelAddress(image);
        if (address == MemoryUtil.NULL) throw new IllegalStateException("Image storage has been released");
        return MemoryUtil.memByteBuffer(address, image.getWidth() * image.getHeight() * 4);
    }

    // The game declares NativeImage final. The loader adds this interface during class transformation.
    private static long pixelAddress(Object source) {
        if (source instanceof ImagePixels pixels) {
            return pixels.getPixelAddress();
        }
        throw new IllegalStateException("NativeImage is missing its pixel accessor");
    }

    static void register(TextureManager manager, String path, Model.Image source, int cutoff) {
        var image = new NativeImage(source.width(), source.height(), false);
        try {
            source.copyTo(pixels(image), cutoff);
            manager.register(Identifiers.create(path), new DynamicTexture(image));
        } catch (RuntimeException | Error e) {
            image.close();
            throw e;
        }
    }
}
