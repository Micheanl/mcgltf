package github.micheanl.mcgltf;

import github.micheanl.mcgltf.resources.Identifiers;
import java.io.ByteArrayInputStream;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.resources.Resource;

public final class TextureResources {
    private static final ConcurrentHashMap<Object, byte[]> IMAGES = new ConcurrentHashMap<>();

    static volatile long frame;

    private TextureResources() {}

    public static void beginFrame() {
        frame++;
    }

    static void register(String path, byte[] data) {
        IMAGES.put(Identifiers.create(path), data);
    }

    static void remove(String path) {
        IMAGES.remove(Identifiers.create(path));
    }

    public static Resource find(Object id) {
        byte[] bytes = IMAGES.get(id);
        if (bytes == null) {
            return null;
        }
        var source = Minecraft.getInstance().getResourceManager().listPacks().findFirst().orElseThrow();
        return new Resource(source, () -> new ByteArrayInputStream(bytes));
    }
}
