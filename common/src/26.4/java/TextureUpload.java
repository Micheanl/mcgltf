package github.micheanl.mcgltf;

import com.mojang.blaze3d.platform.NativeImage;
import github.micheanl.mcgltf.resources.Identifiers;
import java.nio.ByteBuffer;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureProvider2d;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class TextureUpload extends TextureProvider2d {
    private final int width;
    private final int height;
    private final byte[] pixels;

    private TextureUpload(Model.Image source, int cutoff) {
        width = source.width();
        height = source.height();
        pixels = new byte[source.pixels().remaining()];
        source.copyTo(ByteBuffer.wrap(pixels), cutoff);
    }

    static void register(TextureManager manager, String path, Model.Image source, int cutoff) {
        manager.registerProvider(Identifiers.create(path), new TextureUpload(source, cutoff));
    }

    @Override
    public TextureContents prepareState(ResourceManager resources, Identifier id) {
        var image = new NativeImage(width, height, false);
        try {
            image.getPixelBytes().put(pixels);
            return new TextureContents(image, null);
        } catch (RuntimeException | Error e) {
            image.close();
            throw e;
        }
    }
}
