package github.micheanl.mcgltf;

import github.micheanl.mcgltf.compat.MaterialMipmaps;
import github.micheanl.mcgltf.resources.Identifiers;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.renderer.texture.TextureManager;

final class Textures implements AutoCloseable {
    record Maps(byte[] color, byte[] normal, byte[] specular, Map<Material.Channel, byte[]> channels) {
        static Maps read(Directory directory, boolean extended) {
            byte[] color = copy(directory.buffer());
            byte[] normal = copy(directory.buffer());
            byte[] specular = copy(directory.buffer());
            if (!extended) return new Maps(color, normal, specular, Map.of());
            var channels = new EnumMap<Material.Channel, byte[]>(Material.Channel.class);
            int count = directory.number();
            var names = Material.Channel.values();
            for (int i = 0; i < count; i++) channels.put(names[directory.number()], copy(directory.buffer()));
            return new Maps(color, normal, specular, channels);
        }

        private static byte[] copy(ByteBuffer source) {
            byte[] data = new byte[source.remaining()];
            source.get(data);
            return data;
        }
    }

    static final class Texture<T> {
        final String path;
        private final boolean shader;
        private RenderLayers layers;
        private ShaderPacks.Adapter adapter;
        private Map<Material.Channel, String> channels = Map.of();
        private T state;
        private long frame = -1;

        Texture(String path, boolean shader) {
            this.path = path;
            this.shader = shader;
        }

        void retain() {
            frame = TextureResources.frame();
        }

        T state() { return state; }

        RenderLayers layers() {
            if (layers == null) {
                layers = RenderLayers.create(shader ? path + ".png" : path);
            }
            return layers;
        }
    }

    private final Map<Long, ArrayList<Texture<ByteBuffer>>> materials = new HashMap<>();
    private final Map<Long, ArrayList<Texture<Integer>>> images = new HashMap<>();
    private final Map<Integer, Optional<Texture<int[]>>> atlases = new HashMap<>();
    private final Map<String, Texture<Void>> resources = new HashMap<>();
    private final TextureManager manager;
    private final String prefix;
    private final ShaderFormat format;
    long pbrBakes;

    Textures(TextureManager manager, String prefix, ShaderFormat format) {
        this.manager = manager;
        this.prefix = prefix;
        this.format = format;
    }

    // A collector can still reference a layer until the frame has finished.
    private <T> Texture<T> acquire(Map<Long, ArrayList<Texture<T>>> group, long key, T state, boolean shader,
                                   ShaderPacks.Adapter adapter) {
        var slots = group.computeIfAbsent(key, ignored -> new ArrayList<>(1));
        Texture<T> free = null;
        for (var slot : slots) {
            if (state.equals(slot.state) && slot.adapter == adapter) {
                return slot;
            }
            if (free == null && slot.frame != TextureResources.frame()) {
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

    Texture<Integer> vanilla(Model model, Material surface, Material.Channel channel, boolean raw) {
        int textureIndex = surface.textureIndex(channel);
        int image = textureIndex < 0 ? model.images.size() : model.textures().get(textureIndex).image();
        int count = model.images.size() + 1;
        int cutoff = -1;
        if (!raw) {
            cutoff = channel == Material.Channel.EMISSIVE ? 0 : switch (surface.alphaMode()) {
                case MASK -> threshold(surface.alpha(), surface.alphaCutoff());
                case BLEND -> -1;
                case OPAQUE -> 0;
            };
        }
        long key = cutoff < 0 ? (long) count + image : cutoff == 0 ? image : 2L * count + surface.base() / Material.SIZE;
        return image(model, image, key, cutoff);
    }

    String map(Model model, Material surface, Material.Channel channel, boolean enabled, String fallback) {
        if (!enabled || surface.textureIndex(channel) < 0) {
            return fallback;
        }
        var texture = vanilla(model, surface, channel, true);
        texture.retain();
        return texture.path;
    }

    private Texture<Integer> image(Model model, int image, long key, int cutoff) {
        var texture = acquire(images, key, cutoff, false, null);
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

    Texture<int[]> atlas(ModelInstance instance, int material) {
        return atlases.computeIfAbsent(material, index -> uploadAtlas(instance, index)).orElse(null);
    }

    private Optional<Texture<int[]>> uploadAtlas(ModelInstance instance, int index) {
        var output = Directory.result();
        var atlas = Bindings.materialAtlas(instance.gpuHandle(), index, PosePipeline.textureLimit(), output);
        if (atlas == null) throw new IllegalStateException(Directory.error(output));
        try {
            var directory = new Directory(output);
            int width = directory.number();
            if (width == 0) return Optional.empty();
            var image = new Model.Image(width, directory.number(), directory.buffer());
            var texture = new Texture<int[]>(prefix + "atlas/" + index, false);
            texture.state = new int[Material.Channel.values().length * 4];
            directory.buffer().asIntBuffer().get(texture.state);
            directory.finish();
            TextureUpload.register(manager, texture.path, image, -1);
            Profiling.current().incrementCounter("mcgltf.atlasBytes", image.pixels().remaining());
            return Optional.of(texture);
        } finally {
            Bindings.releaseAtlas(atlas);
        }
    }

    Texture<?> shader(ModelInstance instance, int batchIndex, ShaderPacks.Adapter adapter) {
        var batch = instance.batches.get(batchIndex);
        int material = batch.material();
        if (adapter == null) {
            var source = instance.shaderTextures().get(material);
            if (source != null) {
                var external = resources.computeIfAbsent(source, path -> new Texture<>(path, false));
                if (ShaderPacks.irisActive()) MaterialMipmaps.track(manager, LayerTextures.location(source), format);
                return external;
            }
        }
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
        var parameters = adapter == null ? surface.slice(first, end - first) : surface.slice(start, Material.SIZE);
        var texture = acquire(materials, key, parameters, true, adapter);
        if (parameters.equals(texture.state) && texture.adapter == adapter) {
            return texture;
        }
        Profiling.current().incrementCounter("mcgltf.pbrBakes");
        var maps = instance.bake(batchIndex, format, adapter == null ? 0 : adapter.channels());
        pbrBakes++;
        var path = texture.path;
        if (texture.state != null) {
            release(texture);
        }
        var color = path + ".png";
        TextureResources.register(color, maps.color);
        TextureResources.register(path + "_n.png", maps.normal);
        TextureResources.register(path + "_s.png", maps.specular);
        try {
            manager.getTexture(Identifiers.create(color));
            if (adapter == null && ShaderPacks.irisActive()) MaterialMipmaps.track(manager, LayerTextures.location(color), format);
            if (adapter != null) {
                texture.adapter = adapter;
                var paths = new EnumMap<Material.Channel, String>(Material.Channel.class);
                texture.channels = paths;
                for (var entry : maps.channels.entrySet()) {
                    String name = path + "_" + entry.getKey().name().toLowerCase(Locale.ROOT) + ".png";
                    paths.put(entry.getKey(), name);
                    TextureResources.register(name, entry.getValue());
                    manager.getTexture(Identifiers.create(name));
                }
                texture.layers = adapter.layers().apply(new ShaderPacks.Surface(instance.surface(material).snapshot(),
                        format, color, path + "_n.png", path + "_s.png", paths));
            }
            texture.state = ByteBuffer.allocate(parameters.remaining()).put(parameters).flip();
            return texture;
        } catch (RuntimeException | Error e) {
            release(texture);
            throw e;
        }
    }

    private void release(Texture<?> texture) {
        var path = texture.path;
        for (var name : texture.channels.values()) {
            TextureResources.remove(name);
            manager.release(Identifiers.create(name));
        }
        texture.channels = Map.of();
        texture.adapter = null;
        texture.layers = null;
        texture.state = null;
        TextureResources.remove(path + ".png");
        TextureResources.remove(path + "_n.png");
        TextureResources.remove(path + "_s.png");
        manager.release(Identifiers.create(path + ".png"));
    }

    void clearShaders() {
        resources.clear();
        atlases.values().forEach(atlas -> atlas.ifPresent(texture -> manager.release(Identifiers.create(texture.path))));
        atlases.clear();
        materials.values().forEach(group -> group.forEach(this::release));
        materials.clear();
    }

    @Override
    public void close() {
        clearShaders();
        images.values().forEach(group -> group.forEach(texture -> manager.release(Identifiers.create(texture.path))));
        images.clear();
    }
}
