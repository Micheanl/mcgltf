package github.micheanl.mcgltf;

import github.micheanl.mcgltf.resources.Identifiers;
import java.nio.ByteBuffer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;

final class FloatTexture {
    static final int PIXELS_PER_VECTOR = Float.BYTES;

    private final DynamicTexture texture;
    private final ByteBuffer data;

    FloatTexture(TextureManager manager, String path, ByteBuffer data, int width, int height) {
        this.data = data;
        TextureUpload.register(manager, path, new Model.Image(width, height, data), -1);
        texture = (DynamicTexture) manager.getTexture(Identifiers.create(path));
    }

    void update() {
        TextureUpload.pixels(texture.getPixels()).put(data.duplicate());
        texture.upload();
    }
}
