package github.micheanl.mcgltf;

import com.mojang.blaze3d.platform.NativeImage;
import github.micheanl.mcgltf.resources.Identifiers;
import java.nio.ByteBuffer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import org.lwjgl.system.MemoryUtil;

final class TextureUpload {
    private TextureUpload() {}

    static void register(TextureManager manager, String path, int width, int height, ByteBuffer pixels) {
        var image = new NativeImage(width, height, false);
        try {
            MemoryUtil.memCopy(MemoryUtil.memAddress(pixels), image.getPointer(), pixels.remaining());
            manager.register(Identifiers.create(path), new DynamicTexture(() -> path, image));
        } catch (RuntimeException | Error e) {
            image.close();
            throw e;
        }
    }
}
