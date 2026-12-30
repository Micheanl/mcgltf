package github.micheanl.mcgltf;

import com.mojang.blaze3d.platform.NativeImage;
import github.micheanl.mcgltf.mixin.ImagePixels;
import github.micheanl.mcgltf.resources.Identifiers;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import org.lwjgl.system.MemoryUtil;

final class TextureUpload {
    private TextureUpload() {}

    static void register(TextureManager manager, String path, Model.Image source, int cutoff) {
        var image = new NativeImage(source.width(), source.height(), false);
        try {
            long address = ((ImagePixels) (Object) image).getPixelAddress();
            source.copyTo(MemoryUtil.memByteBuffer(address, source.pixels().remaining()), cutoff);
            manager.register(Identifiers.create(path), new DynamicTexture(image));
        } catch (RuntimeException | Error e) {
            image.close();
            throw e;
        }
    }
}
