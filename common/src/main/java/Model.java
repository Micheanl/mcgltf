package github.micheanl.mcgltf;

import com.sun.jna.Pointer;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

public final class Model implements AutoCloseable {
    @FunctionalInterface
    public interface Resolver {
        ByteBuffer read(String relativePath) throws IOException;
    }

    public enum Topology {
        POINTS,
        LINES,
        TRIANGLES
    }

    public enum LightType {
        DIRECTIONAL,
        POINT,
        SPOT
    }

    public record Scene(String name, List<Integer> roots) {
        public Scene {
            roots = List.copyOf(roots);
        }
    }

    public record Node(String name, int parent, int mesh, int skin, int camera, int light,
                       List<String> morphTargets) {
        public Node {
            morphTargets = List.copyOf(morphTargets);
        }
    }

    public record Animation(String name, float durationSeconds) {}

    public record Camera(String name, boolean perspective) {}

    public record Light(String name, LightType type) {}

    public record Texture(int image, int wrapS, int wrapT, int minFilter, int magFilter) {}

    public record Primitive(Topology topology, int material, int vertexCount, int indexCount) {}

    record Attribute(int set, ByteBuffer data) {}

    record Mesh(Primitive primitive, ByteBuffer vertices, IntBuffer indices, int storage, int tangentStorage, int groups, int targets,
                List<Attribute> coordinates, List<Attribute> colors) {
        Mesh subset(IntBuffer elements) {
            var part = new Primitive(primitive.topology, primitive.material, primitive.vertexCount, elements.remaining());
            return new Mesh(part, vertices, elements.asReadOnlyBuffer(), storage, tangentStorage, groups, targets, coordinates, colors);
        }

        int slot(int set) {
            if (set < 2) return set;
            for (int i = 0; i < coordinates.size(); i++) {
                if (coordinates.get(i).set == set) return i + 2;
            }
            return -1;
        }

        ByteBuffer color(int set) {
            if (set > 0) {
                for (var plane : colors) if (plane.set == set) return plane.data;
            }
            return null;
        }
    }
    record Image(int width, int height, ByteBuffer pixels) {
        static final Image WHITE = new Image(1, 1, ByteBuffer.allocate(4).putInt(0, -1));

        Image {
            if (width <= 0 || height <= 0 || (long) width * height * 4 != pixels.remaining()) {
                throw new IllegalArgumentException("Invalid RGBA image dimensions");
            }
        }

        void copyTo(ByteBuffer target, int cutoff) {
            target.put(0, pixels, 0, pixels.remaining());
            if (cutoff >= 0) {
                for (int i = 3; i < pixels.remaining(); i += 4) {
                    target.put(i, (byte) (Byte.toUnsignedInt(target.get(i)) >= cutoff ? 255 : 0));
                }
            }
        }
    }

    private Pointer handle;
    private final int defaultScene;
    private final List<Scene> scenes;
    private final List<Node> nodes;
    private final Rig rig;
    private final List<Animation> animations;
    private final List<String> variants;
    private final List<Camera> cameras;
    private final List<Light> lights;
    private final List<String> materials;
    private final List<Texture> textures;
    private final List<Primitive> primitives;
    final List<Image> images;
    final List<Mesh> geometry;

    private Model(Pointer handle, Directory data) {
        this.handle = handle;
        defaultScene = data.number();
        scenes = data.list(() -> new Scene(data.text(), data.list(data::number)));
        nodes = data.list(() -> new Node(data.text(), data.number(), data.number(), data.number(),
                data.number(), data.number(), data.list(data::text)));
        rig = new Rig(this, data);
        animations = data.list(() -> new Animation(data.text(), data.value()));
        variants = data.list(data::text);
        cameras = data.list(() -> new Camera(data.text(), data.number() != 0));
        lights = data.list(() -> new Light(data.text(), LightType.values()[data.number()]));
        materials = data.list(data::text);
        images = data.list(() -> new Image(data.number(), data.number(), data.buffer()));
        textures = data.list(() -> new Texture(data.number(), data.number(), data.number(),
                data.number(), data.number()));
        geometry = data.list(() -> readGeometry(data));
        primitives = geometry.stream().map(Mesh::primitive).toList();
        data.finish();
    }

    private static Mesh readGeometry(Directory data) {
        var topology = switch (data.number()) {
            case 0 -> Topology.POINTS;
            case 1 -> Topology.LINES;
            case 4 -> Topology.TRIANGLES;
            default -> throw new IllegalStateException("Unknown primitive topology");
        };
        int material = data.number();
        var vertices = data.buffer();
        var indices = data.buffer().asIntBuffer();
        var info = new Primitive(topology, material, vertices.remaining() / Geometry.STRIDE, indices.remaining());
        return new Mesh(info, vertices, indices, data.number(), data.number(), data.number(), data.number(),
                data.list(() -> new Attribute(data.number(), data.buffer())),
                data.list(() -> new Attribute(data.number(), data.buffer())));
    }

    public static Model load(Path file) throws IOException {
        var source = file.toRealPath();
        return load(source.getParent(), source);
    }

    public static Model load(Path root, Path file) throws IOException {
        var directory = root.toRealPath();
        var source = directory.resolve(file).toRealPath();
        return load(map(directory, source), name -> map(directory, source.resolveSibling(name).toRealPath()));
    }

    private static ByteBuffer map(Path root, Path path) throws IOException {
        if (!path.startsWith(root)) {
            throw new IOException("Resource is outside the model directory");
        }
        try (var file = FileChannel.open(path)) {
            long size = file.size();
            if (size <= 0 || size > 512L << 20) {
                throw new IOException("Invalid glTF file size " + size);
            }
            return file.map(FileChannel.MapMode.READ_ONLY, 0, size);
        }
    }

    public static Model load(ByteBuffer data) throws IOException {
        return load(data, name -> {
            throw new IOException("External resource requires a resolver for " + name);
        });
    }

    public static Model load(ByteBuffer data, Resolver resolver) throws IOException {
        Objects.requireNonNull(resolver);
        if (!data.hasRemaining() || data.remaining() > 512 << 20) {
            throw new IOException("Invalid glTF buffer size " + data.remaining());
        }
        Bootstrap.initialize();
        var result = Directory.result();
        var handle = Bindings.load(data, resolver, result);
        return open(handle, result);
    }

    static Model retain(Pointer snapshot) {
        var result = Directory.result();
        var handle = Bindings.retainModel(snapshot, result);
        if (handle == null) throw new IllegalStateException(Directory.error(result));
        return open(handle, result);
    }

    private static Model open(Pointer handle, ByteBuffer result) {
        try {
            return new Model(handle, new Directory(result));
        } catch (RuntimeException | Error e) {
            Bindings.releaseModel(handle);
            throw e;
        }
    }

    public int defaultScene() { return defaultScene; }
    public List<Scene> scenes() { return scenes; }
    public List<Node> nodes() { return nodes; }
    public Rig rig() { return rig; }
    public Pose pose() { return new Pose(this); }
    public List<Animation> animations() { return animations; }
    public List<String> variants() { return variants; }
    public List<Camera> cameras() { return cameras; }
    public List<Light> lights() { return lights; }
    public List<String> materials() { return materials; }
    public List<Texture> textures() { return textures; }
    public List<Primitive> primitives() { return primitives; }

    public int triangleCount() {
        return primitives.stream().filter(p -> p.topology() == Topology.TRIANGLES)
                .mapToInt(p -> p.indexCount() / 3).sum();
    }

    public ModelInstance instantiate() {
        return instantiate(defaultScene);
    }

    public synchronized boolean isClosed() { return handle == null; }

    synchronized void requireOpen() {
        if (handle == null) {
            throw new IllegalStateException("Model has been closed");
        }
    }

    public ModelInstance instantiate(int scene) {
        return instantiate(scene, 1);
    }

    public synchronized ModelInstance instantiate(int scene, int copies) {
        requireOpen();
        if (copies < 1) {
            throw new IllegalArgumentException("Expected at least one placement");
        }
        Objects.checkIndex(scene, scenes.size());
        var result = Directory.result();
        var state = Bindings.instantiateMany(handle, scene, copies, result);
        if (state == null) {
            throw new IllegalStateException(Directory.error(result));
        }
        try {
            return new ModelInstance(this, scene, copies, state, new Directory(result));
        } catch (RuntimeException | Error e) {
            Bindings.releaseInstance(state);
            throw e;
        }
    }

    @Override
    public synchronized void close() {
        if (handle != null) {
            Bindings.releaseModel(handle);
            handle = null;
        }
    }
}
