package github.micheanl.mcgltf;

import github.micheanl.mcgltf.resources.Identifiers;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;

final class FloatTexture {
    static final int PIXELS_PER_VECTOR = Float.BYTES;

    private final DynamicTexture texture;

    FloatTexture(TextureManager manager, String path, ByteBuffer data, int width, int height) {
        TextureUpload.register(manager, path, new Model.Image(width, height, data), -1);
        texture = (DynamicTexture) manager.getTexture(Identifiers.create(path));
    }

    ByteBuffer writable() {
        return TextureUpload.pixels(texture.getPixels()).order(ByteOrder.nativeOrder());
    }

    void update() { texture.upload(); }
}
