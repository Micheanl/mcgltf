package github.micheanl.mcgltf;

import java.nio.ByteBuffer;

final class TextureStream implements AutoCloseable {
    static int persistentLimit() { return 0; }

    ByteBuffer begin(ByteBuffer data) {
        return data.clear();
    }

    void submit(FloatTexture texture) {
        texture.update();
    }

    @Override
    public void close() {}
}
