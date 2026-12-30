package github.micheanl.mcgltf;

import github.micheanl.mcgltf.resources.Identifiers;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import net.minecraft.server.packs.resources.ResourceManager;

public final class ModelResources {
    private ModelResources() {}

    public static Model load(ResourceManager resources, String id) throws IOException {
        var model = Identifiers.parse(id);
        return Model.load(read(resources, id), relative -> {
            var path = Path.of(model.getPath()).resolveSibling(relative).normalize();
            if (path.isAbsolute() || path.startsWith("..")) {
                throw new IOException("Resource is outside the namespace");
            }
            return read(resources, model.getNamespace() + ":" + path.toString().replace('\\', '/'));
        });
    }

    private static ByteBuffer read(ResourceManager resources, String id) throws IOException {
        try (var stream = resources.open(Identifiers.parse(id))) {
            byte[] bytes = stream.readNBytes((256 << 20) + 1);
            if (bytes.length > 256 << 20) {
                throw new IOException("Resource exceeds 256 MiB");
            }
            return ByteBuffer.wrap(bytes);
        }
    }
}
