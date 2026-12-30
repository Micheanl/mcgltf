package github.micheanl.mcgltf;

import com.sun.jna.Pointer;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Objects;
import org.joml.Matrix4f;
import org.joml.Vector3f;

public final class ModelInstance implements AutoCloseable {
    public record Light(float red, float green, float blue, float intensity, float range,
                        float innerConeAngle, float outerConeAngle) {}

    record Batch(int node, int primitive, ByteBuffer transforms, ByteBuffer vertices,
                 ByteBuffer materialIndex, ByteBuffer min, ByteBuffer max,
                 ByteBuffer palette, ByteBuffer weights) {
        int material() { return materialIndex.getInt(0); }
        int count() { return transforms.remaining() / Geometry.MATRIX_SIZE; }
        boolean isDynamic() { return vertices.hasRemaining(); }
    }

    private final Model model;
    private final int scene;
    private Pointer handle;
    private final ByteBuffer world;
    private final ByteBuffer visible;
    final ByteBuffer surfaces;
    final ByteBuffer lights;
    private final ByteBuffer cameras;
    final List<Batch> batches;
    final long dynamicBytes;
    private int animation = -1;
    private double time;
    private boolean looping;
    private boolean playing;
    private int variant = -1;
    long revision;
    private boolean gpu;
    private boolean pendingDeformation;

    ModelInstance(Model model, int scene, Pointer handle, Directory data) {
        this.model = model;
        this.scene = scene;
        this.handle = handle;
        world = data.buffer();
        visible = data.buffer();
        surfaces = data.buffer();
        lights = data.buffer();
        cameras = data.buffer();
        batches = data.list(() -> new Batch(data.number(), data.number(), data.buffer(), data.buffer(),
                data.buffer(), data.buffer(), data.buffer(), data.buffer(), data.buffer()));
        long bytes = 0;
        for (var batch : batches) {
            bytes += batch.vertices().remaining();
        }
        dynamicBytes = bytes;
        data.finish();
    }

    void requireOpen() {
        if (handle == null) {
            throw new IllegalStateException("Model instance has been closed");
        }
    }

    synchronized void withPose(Runnable action) {
        requireOpen();
        action.run();
    }

    Pointer gpuHandle() {
        requireOpen();
        gpu = true;
        return handle;
    }

    // GPU animation updates only the pose. A CPU reader materializes the current vertices once per revision.
    void requireVertices() {
        requireOpen();
        if (pendingDeformation) {
            if (Bindings.deform(handle) != 0) {
                throw new IllegalStateException("Failed to deform glTF vertices");
            }
            pendingDeformation = false;
        }
    }

    synchronized Textures.Maps bake(int batch, ShaderFormat format) {
        requireOpen();
        var output = Directory.result();
        var maps = Bindings.bake(handle, batch, format == ShaderFormat.LAB_PBR ? 0 : 1, output);
        if (maps == null) {
            throw new IllegalStateException(Directory.error(output));
        }
        try {
            var directory = new Directory(output);
            var result = new Textures.Maps(directory.buffer(), directory.buffer(), directory.buffer());
            directory.finish();
            return result;
        } finally {
            Bindings.releaseMaps(maps);
        }
    }

    public synchronized boolean isClosed() { return handle == null; }
    public Model model() { return model; }
    public int scene() { return scene; }
    public int batchCount() { return batches.size(); }
    public synchronized double timeSeconds() { return time; }
    public synchronized boolean isPlaying() { return playing; }
    public synchronized int animation() { return animation; }
    public synchronized int variant() { return variant; }

    public synchronized boolean isVisible(int node) {
        requireOpen();
        return visible.get(node) != 0;
    }

    public synchronized Matrix4f nodeTransform(int node, Matrix4f destination) {
        requireOpen();
        Objects.checkIndex(node, model.nodes().size());
        return Geometry.matrix(world, node * Geometry.MATRIX_SIZE, destination);
    }

    public synchronized Matrix4f projection(int camera, float aspectRatio, Matrix4f destination) {
        requireOpen();
        var lens = model.cameras().get(camera);
        int start = camera * 16;
        float a = cameras.getFloat(start);
        float b = cameras.getFloat(start + 4);
        float near = cameras.getFloat(start + 8);
        float far = cameras.getFloat(start + 12);
        if (lens.perspective()) {
            if (b == 0 && (!(aspectRatio > 0) || !Float.isFinite(aspectRatio))) {
                throw new IllegalArgumentException("A positive camera aspect ratio is required");
            }
            return destination.setPerspective(a, b == 0 ? aspectRatio : b, near, far);
        }
        return destination.setOrtho(-a, a, -b, b, near, far);
    }

    public synchronized Light light(int index) {
        requireOpen();
        int start = Objects.checkIndex(index, model.lights().size()) * 32;
        return new Light(lights.getFloat(start), lights.getFloat(start + 4), lights.getFloat(start + 8),
                lights.getFloat(start + 12), lights.getFloat(start + 16), lights.getFloat(start + 20),
                lights.getFloat(start + 24));
    }

    public synchronized Material material(int index) {
        requireOpen();
        return new Material(model.materials().get(index), surfaces, index);
    }

    public synchronized int materialIndex(int batch) {
        requireOpen();
        return batches.get(batch).material();
    }

    public synchronized int primitive(int batch) {
        return batches.get(batch).primitive();
    }

    public synchronized int copies(int batch) {
        return batches.get(batch).count();
    }

    public synchronized Matrix4f transform(int batch, int copy, Matrix4f destination) {
        requireOpen();
        var draw = batches.get(batch);
        Objects.checkIndex(copy, draw.count());
        return Geometry.matrix(draw.transforms(), copy * Geometry.MATRIX_SIZE, destination);
    }

    public synchronized Vector3f position(int batch, int index, Vector3f destination) {
        requireVertices();
        var draw = batches.get(batch);
        var mesh = model.geometry.get(draw.primitive());
        Objects.checkIndex(index, mesh.primitive().vertexCount());
        var vertices = draw.isDynamic() ? draw.vertices() : mesh.vertices();
        return Geometry.vector(vertices, index * Geometry.WORDS * Integer.BYTES, destination);
    }

    public synchronized void play(String name, boolean loop) {
        var clips = model.animations();
        for (int i = 0; i < clips.size(); i++) {
            if (clips.get(i).name().equals(name)) {
                play(i, loop);
                return;
            }
        }
        throw new IllegalArgumentException("Unknown animation " + name);
    }

    public synchronized void play(int clip, boolean loop) {
        requireOpen();
        Objects.checkIndex(clip, model.animations().size());
        evaluate(clip, 0);
        looping = loop;
        playing = true;
    }

    public synchronized void pause() {
        requireOpen();
        playing = false;
    }

    public synchronized void resume() {
        requireOpen();
        if (animation < 0) {
            throw new IllegalStateException("Select an animation before resuming");
        }
        playing = true;
    }

    public synchronized void stop() {
        requireOpen();
        evaluate(-1, 0);
        playing = false;
    }

    public synchronized void advance(double elapsedSeconds) {
        requireOpen();
        if (!Double.isFinite(elapsedSeconds) || elapsedSeconds < 0) {
            throw new IllegalArgumentException("Elapsed seconds must be finite and nonnegative");
        }
        if (playing && elapsedSeconds > 0) {
            seek(time + elapsedSeconds);
        }
    }

    public synchronized void seek(double seconds) {
        requireOpen();
        if (animation < 0) {
            throw new IllegalStateException("Select an animation before seeking");
        }
        if (!Double.isFinite(seconds) || seconds < 0) {
            throw new IllegalArgumentException("Time must be finite and nonnegative");
        }
        double duration = model.animations().get(animation).durationSeconds();
        double position = looping && duration > 0 ? seconds % duration : Math.min(seconds, duration);
        if (position != time) {
            evaluate(animation, position);
        }
        if (duration == 0 || (!looping && seconds >= duration)) {
            playing = false;
        }
    }

    private void evaluate(int clip, double seconds) {
        int result = gpu ? Bindings.samplePose(handle, clip, (float) seconds)
                : Bindings.sample(handle, clip, (float) seconds);
        if (result != 0) {
            throw new IllegalStateException("Failed to evaluate animation " + clip + " at " + seconds);
        }
        pendingDeformation = gpu;
        animation = clip;
        time = seconds;
        revision++;
    }

    public synchronized void selectVariant(String name) {
        int index = model.variants().indexOf(name);
        if (index < 0) {
            throw new IllegalArgumentException("Unknown material variant " + name);
        }
        selectVariant(index);
    }

    public synchronized void selectVariant(int index) {
        requireOpen();
        if (variant == index) {
            return;
        }
        if (Bindings.variant(handle, index) != 0) {
            throw new IllegalArgumentException("Unknown material variant " + index);
        }
        variant = index;
        revision++;
    }

    public synchronized void resetVariant() {
        selectVariant(-1);
    }

    public synchronized void setWeight(int node, int target, float weight) {
        changeWeight(node, target, weight, true);
    }

    public synchronized void resetWeight(int node, int target) {
        changeWeight(node, target, 0, false);
    }

    private void changeWeight(int node, int target, float value, boolean enabled) {
        requireOpen();
        if (Bindings.weight(handle, node, target, value, enabled ? 1 : 0) != 0) {
            throw new IllegalArgumentException("Invalid morph target or weight for node " + node);
        }
        evaluate(animation, time);
    }

    @Override
    public synchronized void close() {
        if (handle != null) {
            Bindings.releaseInstance(handle);
            handle = null;
            playing = false;
        }
    }
}
