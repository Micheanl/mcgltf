package github.micheanl.mcgltf;

import github.micheanl.mcgltf.resources.Identifiers;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.renderer.texture.TextureManager;

final class Textures implements AutoCloseable {
    record Maps(byte[] color, byte[] normal, byte[] specular) {
        Maps(ByteBuffer color, ByteBuffer normal, ByteBuffer specular) {
            this(copy(color), copy(normal), copy(specular));
        }

        private static byte[] copy(ByteBuffer source) {
            byte[] data = new byte[source.remaining()];
            source.get(data);
            return data;
        }
    }

    static final class Texture<T> {
        final String path;
        final RenderLayers layers;
        private T state;
        private long frame = -1;

        Texture(String path, boolean shader) {
            this.path = path;
            layers = RenderLayers.create(shader ? path + ".png" : path);
        }

        RenderLayers use() {
            frame = TextureResources.frame;
            return layers;
        }
    }

    private final Map<Long, ArrayList<Texture<ByteBuffer>>> materials = new HashMap<>();
    private final Map<Long, ArrayList<Texture<Integer>>> images = new HashMap<>();
    private final TextureManager manager;
    private final String prefix;
    private final ShaderFormat format;

    Textures(TextureManager manager, String prefix, ShaderFormat format) {
        this.manager = manager;
        this.prefix = prefix;
        this.format = format;
    }

    // A collector can still reference a layer until the frame has finished.
    private <T> Texture<T> acquire(Map<Long, ArrayList<Texture<T>>> group, long key, T state, boolean shader) {
        var slots = group.computeIfAbsent(key, ignored -> new ArrayList<>(1));
        Texture<T> free = null;
        for (int i = 0; i < slots.size(); i++) {
            var slot = slots.get(i);
            if (state.equals(slot.state)) {
                return slot;
            }
            if (free == null && slot.frame != TextureResources.frame) {
                free = slot;
            }
        }
        if (free == null) {
            var path = prefix + (shader ? "material/" : "") + Long.toHexString(key);
            free = new Texture<>(slots.isEmpty() ? path : path + "_" + slots.size(), shader);
            slots.add(free);
        }
        return free;
    }

    Texture<Integer> vanilla(Model model, int image, int mode, ByteBuffer surface, int base) {
        int count = model.images.size() + 1;
        long key = switch (mode) {
            case 1 -> 2L * count + base / Material.SIZE;
            case 2 -> count + image;
            default -> image;
        };
        int cutoff = switch (mode) {
            case 1 -> threshold(surface.getFloat(base + 12), surface.getFloat(base + 48));
            case 2 -> -1;
            default -> 0;
        };
        var texture = acquire(images, key, cutoff, false);
        if (texture.state == null || texture.state != cutoff) {
            var source = image == model.images.size() ? Model.Image.WHITE : model.images.get(image);
            TextureUpload.register(manager, texture.path, source, cutoff);
            texture.state = cutoff;
        }
        return texture;
    }

    static int threshold(float alpha, float cutoff) {
        int low = 0;
        int high = 256;
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (middle / 255f * alpha >= cutoff) {
                high = middle;
            } else {
                low = middle + 1;
            }
        }
        return low;
    }

    Texture<ByteBuffer> shader(ModelInstance instance, int batchIndex) {
        var batch = instance.batches.get(batchIndex);
        int material = batch.material();
        var surface = instance.surfaces;
        int start = material * Material.SIZE;
        int reference = start + Material.FACTORS * Float.BYTES;
        float uv = surface.getFloat(reference + 20);
        long key = (long) material << 32;
        // Moving all maps together only changes the vertex UVs.
        int end = reference;
        for (int offset = reference + 32; offset < start + Material.SIZE; offset += 32) {
            if (surface.getFloat(offset + 24) < 0) {
                continue;
            }
            if (surface.getFloat(offset + 20) != uv) {
                key |= batch.primitive() + 1L;
            }
            if (surface.getLong(offset) != surface.getLong(reference)
                    || surface.getLong(offset + 8) != surface.getLong(reference + 8)
                    || surface.getLong(offset + 16) != surface.getLong(reference + 16)) {
                end = offset + Material.MAP_SIZE * Float.BYTES;
            }
        }
        int first = start + (surface.getFloat(start + 52) == 1 ? 12 : 16);
        var parameters = surface.slice(first, end - first);
        var texture = acquire(materials, key, parameters, true);
        if (parameters.equals(texture.state)) {
            return texture;
        }
        var maps = instance.bake(batchIndex, format);
        var path = texture.path;
        if (texture.state != null) {
            release(path);
            texture.state = null;
        }
        var color = path + ".png";
        TextureResources.register(color, maps.color);
        TextureResources.register(path + "_n.png", maps.normal);
        TextureResources.register(path + "_s.png", maps.specular);
        try {
            manager.getTexture(Identifiers.create(color));
            texture.state = ByteBuffer.allocate(parameters.remaining()).put(parameters).flip();
            return texture;
        } catch (RuntimeException | Error e) {
            release(path);
            throw e;
        }
    }

    private void release(String path) {
        TextureResources.remove(path + ".png");
        TextureResources.remove(path + "_n.png");
        TextureResources.remove(path + "_s.png");
        manager.release(Identifiers.create(path + ".png"));
    }

    void clearShaders() {
        materials.values().forEach(group -> group.forEach(texture -> release(texture.path)));
        materials.clear();
    }

    @Override
    public void close() {
        clearShaders();
        images.values().forEach(group -> group.forEach(texture -> manager.release(Identifiers.create(texture.path))));
        images.clear();
    }
}
