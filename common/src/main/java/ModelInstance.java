package github.micheanl.mcgltf;

import com.sun.jna.Pointer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector2f;
import org.joml.Vector3d;
import org.joml.Vector3f;

public final class ModelInstance implements AutoCloseable {
    public record Light(float red, float green, float blue, float intensity, float range,
                        float innerConeAngle, float outerConeAngle) {}

    record Batch(int node, int primitive, ByteBuffer transforms, int vertexBytes,
                 ByteBuffer materialIndex, ByteBuffer min, ByteBuffer max,
                 ByteBuffer palette, ByteBuffer weights, ByteBuffer version) {
        long revision() { return version.getLong(0); }
        int material() { return materialIndex.getInt(0); }
        int count() { return transforms.remaining() / Geometry.MATRIX_SIZE; }
        boolean isDynamic() { return vertexBytes != 0; }

        void bounds(Matrix4d transform, Vector3d low, Vector3d high) {
            transform.transformAab(min.getFloat(0), min.getFloat(4), min.getFloat(8),
                    max.getFloat(0), max.getFloat(4), max.getFloat(8), low, high);
        }

        Vector3f center(Vector3f destination) {
            return destination.set(
                    (min.getFloat(0) + max.getFloat(0)) * 0.5f,
                    (min.getFloat(4) + max.getFloat(4)) * 0.5f,
                    (min.getFloat(8) + max.getFloat(8)) * 0.5f);
        }
    }

    private Set<PunctualLights> lightGroups;
    private final Model model;
    private final int scene;
    private final int copyCount;
    private ByteBuffer matrices;
    private ByteBuffer edits;
    private ByteBuffer staging;
    private PoseSnapshot snapshot;
    private ByteBuffer[] vertices;
    private ByteBuffer[] vertexFrames;
    private final long[] deformed;
    private final long[] captured;
    private float[][] transformFrames;
    private Pointer handle;
    private final ByteBuffer world;
    private final ByteBuffer visible;
    private final ByteBuffer maskedParts;
    private final ByteBuffer maskedSkins;
    final ByteBuffer surfaces;
    private final Material[] materials;
    final ByteBuffer lights;
    private final ByteBuffer lightHeader;
    private final ByteBuffer emitters;
    private final ByteBuffer locations;
    private final ByteBuffer cameras;
    final List<Batch> batches;
    final long dynamicBytes;
    final long placements;
    private int animation = -1;
    private double time;
    private boolean looping;
    private boolean playing;
    private int variant = -1;
    private int colorSet;
    private Map<Integer, String> shaderTextures = Map.of();
    long revision;
    private boolean pendingBounds;

    ModelInstance(Model model, int scene, int copyCount, Pointer handle, Directory data) {
        this.copyCount = copyCount;
        this.model = model;
        this.scene = scene;
        this.handle = handle;
        world = data.buffer();
        visible = data.buffer();
        maskedParts = data.buffer();
        maskedSkins = data.buffer();
        surfaces = data.buffer();
        materials = new Material[model.materials().size()];
        lights = data.buffer();
        cameras = data.buffer();
        batches = data.list(() -> new Batch(data.number(), data.number(), data.buffer(), data.number(),
                data.buffer(), data.buffer(), data.buffer(), data.buffer(), data.buffer(), data.buffer()));
        deformed = new long[batches.size()];
        captured = new long[batches.size()];
        lightHeader = data.buffer();
        emitters = data.buffer();
        locations = data.buffer();
        long bytes = 0;
        long count = 0;
        for (var batch : batches) {
            count += batch.count();
            bytes += batch.vertexBytes();
        }
        dynamicBytes = bytes;
        pendingBounds = bytes > 0;
        placements = count;
        data.finish();
    }

    void requireOpen() {
        if (handle == null) {
            throw new IllegalStateException("Model instance has been closed");
        }
    }

    int lightRecords() {
        return lightHeader.getInt(0);
    }

    int lightRevision() { return lightHeader.getInt(Integer.BYTES); }

    int lightingBytes() {
        return Math.multiplyExact(lightRecords(), 16 * Float.BYTES);
    }

    void writeLights(ByteBuffer destination) {
        destination.put(destination.position(), emitters, 0, lightingBytes());
    }

    synchronized void withPose(Runnable action) {
        requireOpen();
        action.run();
    }

    Pointer gpuHandle() {
        requireOpen();
        return handle;
    }

    synchronized void restore(Pointer state, int material, int clip, double seconds) {
        requireOpen();
        if (Bindings.restoreFrame(handle, state) != 0) throw new IllegalStateException("Incompatible recorded pose");
        animation = clip;
        time = seconds;
        variant = material;
        playing = false;
        pendingBounds = dynamicBytes > 0;
        transformsChanged();
    }

    private ByteBuffer vertices(int index) {
        requireOpen();
        var batch = batches.get(index);
        if (!batch.isDynamic()) return model.geometry.get(batch.primitive()).vertices();
        if (vertices == null) vertices = new ByteBuffer[batches.size()];
        if (vertices[index] == null || deformed[index] != batch.revision()) {
            long address = Bindings.deform(handle, index);
            if (address == 0) throw new IllegalStateException("Failed to deform glTF batch " + index);
            if (vertices[index] == null) vertices[index] = Directory.view(address, batch.vertexBytes());
            deformed[index] = batch.revision();
        }
        return vertices[index];
    }

    ByteBuffer verticesForDraw(int index) {
        requireOpen();
        var batch = batches.get(index);
        if (vertexFrames == null) vertexFrames = new ByteBuffer[batches.size()];
        if (vertexFrames[index] == null || captured[index] != batch.revision()) {
            vertexFrames[index] = RenderContext.captureVertices(vertices(index));
            captured[index] = batch.revision();
        }
        return vertexFrames[index];
    }

    float[] transformsForDraw(int index, Placements copies) {
        requireOpen();
        var source = batches.get(index).transforms();
        // A culled subset belongs to one view. Only the complete, ordered batch is reusable.
        if (copies.indices() != null) return copies.snapshot(source);
        if (transformFrames == null) transformFrames = new float[batches.size()][];
        var frame = transformFrames[index];
        if (frame == null) {
            frame = copies.snapshot(source);
            transformFrames[index] = frame;
        }
        return frame;
    }

    private void transformsChanged() {
        if (transformFrames != null) Arrays.fill(transformFrames, null);
        revision++;
    }

    void measure() {
        if (pendingBounds) {
            if (Bindings.measure(handle) != 0) {
                throw new IllegalStateException("Cannot measure animated glTF geometry");
            }
            pendingBounds = false;
        }
    }

    public synchronized boolean bounds(Matrix4dc transform, Vector3d minimum, Vector3d maximum) {
        requireOpen();
        if (minimum == maximum || !transform.isAffine() || !transform.isFinite()) {
            throw new IllegalArgumentException("Expected two distinct destinations and a finite affine transform");
        }
        measure();
        var local = new Matrix4f();
        var matrix = new Matrix4d();
        var lo = new Vector3d();
        var hi = new Vector3d();
        boolean found = false;
        for (var batch : batches) {
            if (!isMeshVisible(batch.node())) {
                continue;
            }
            for (int copy = 0; copy < batch.count(); copy++) {
                Geometry.matrix(batch.transforms(), copy * Geometry.MATRIX_SIZE, local);
                transform.mul(local, matrix);
                batch.bounds(matrix, lo, hi);
                if (found) {
                    minimum.min(lo);
                    maximum.max(hi);
                } else {
                    minimum.set(lo);
                    maximum.set(hi);
                    found = true;
                }
            }
        }
        return found;
    }

    synchronized Textures.Maps bake(int batch, ShaderFormat format) {
        return bake(batch, format, 0);
    }

    synchronized Textures.Maps bake(int batch, ShaderFormat format, int channels) {
        requireOpen();
        var output = Directory.result();
        var maps = Bindings.bakeMaterial(handle, batch, format == ShaderFormat.LAB_PBR ? 0 : 1, channels, output);
        if (maps == null) {
            throw new IllegalStateException(Directory.error(output));
        }
        try {
            var directory = new Directory(output);
            var result = Textures.Maps.read(directory, channels != 0);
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
    public synchronized int colorSet() { return colorSet; }

    public synchronized void selectColors(int set) {
        requireOpen();
        if (set == colorSet) return;
        if (set < 0 || set > 0 && model.geometry.stream().noneMatch(mesh -> mesh.color(set) != null)) {
            throw new IllegalArgumentException("Unknown color set " + set);
        }
        colorSet = set;
        revision++;
    }

    Map<Integer, String> shaderTextures() { return shaderTextures; }

    synchronized void shaderTextures(Map<Integer, String> textures) {
        requireOpen();
        if (shaderTextures.equals(textures)) return;
        shaderTextures = Map.copyOf(textures);
        revision++;
    }

    public synchronized Vector2f textureCoordinates(int batch, int vertex, int set, Vector2f destination) {
        requireOpen();
        var mesh = model.geometry.get(batches.get(batch).primitive());
        Objects.checkIndex(vertex, mesh.primitive().vertexCount());
        int slot = mesh.slot(set);
        if (slot < 0) throw new IllegalArgumentException("Unknown texture coordinates " + set);
        if (slot < 2) {
            int offset = vertex * Geometry.STRIDE + (slot == 0 ? Geometry.UV : Geometry.SECONDARY_UV);
            return destination.set(offset, mesh.vertices());
        }
        return destination.set(vertex * 2 * Float.BYTES, mesh.coordinates().get(slot - 2).data());
    }

    public synchronized boolean isVisible(int node) {
        requireOpen();
        return visible.get(node) != 0;
    }

    public synchronized boolean isMeshVisible(int node) {
        requireOpen();
        return visible.get(node) == 1;
    }

    boolean masked(int node) {
        return (maskedParts.get(node) & 1) != 0;
    }

    boolean hasMaskedParts(Batch batch) {
        int skin = model.nodes().get(batch.node()).skin();
        return skin >= 0 && maskedSkins.get(skin) != 0;
    }

    public synchronized Matrix4f nodeTransform(int node, Matrix4f destination) {
        requireOpen();
        Objects.checkIndex(node, model.nodes().size());
        return Geometry.matrix(world, node * Geometry.MATRIX_SIZE, destination);
    }

    public synchronized PoseSnapshot snapshot() {
        requireOpen();
        if (snapshot == null || snapshot.revision() != revision) {
            snapshot = new PoseSnapshot(model.rig(), revision, world, visible, locations);
        }
        return snapshot;
    }

    public synchronized boolean socket(int node, int placement, Matrix4f destination) {
        requireOpen();
        Objects.checkIndex(placement, copyCount);
        if (!isVisible(node)) return false;
        placement(placement, destination).mul(nodeTransform(node, new Matrix4f()));
        return true;
    }

    public synchronized float verticalFieldOfView(int camera) {
        requireOpen();
        if (!model.cameras().get(camera).perspective()) {
            throw new IllegalArgumentException("Orthographic cameras have no field of view");
        }
        return cameras.getFloat(camera * 4 * Float.BYTES);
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

    Material surface(int index) {
        if (materials[index] == null) {
            materials[index] = new Material(model.materials().get(index), surfaces, index);
        }
        return materials[index];
    }

    public synchronized Material material(int index) {
        requireOpen();
        return surface(index).snapshot();
    }

    public synchronized int materialIndex(int batch) {
        requireOpen();
        return batches.get(batch).material();
    }

    public synchronized int primitive(int batch) {
        return batches.get(batch).primitive();
    }

    public int placementCount() { return copyCount; }

    public synchronized Matrix4f placement(int index, Matrix4f destination) {
        requireOpen();
        Objects.checkIndex(index, copyCount);
        return Geometry.matrix(locations, index * Geometry.MATRIX_SIZE, destination);
    }

    public void setPlacement(int index, Matrix4fc transform) {
        setPlacements(index, List.of(transform));
    }

    public synchronized void setPlacements(int first, List<? extends Matrix4fc> transforms) {
        requireOpen();
        Objects.checkFromIndexSize(first, transforms.size(), copyCount);
        if (transforms.isEmpty()) {
            return;
        }
        int bytes = Math.multiplyExact(transforms.size(), Geometry.MATRIX_SIZE);
        if (matrices == null || matrices.capacity() < bytes) {
            matrices = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder());
        }
        int offset = 0;
        for (var transform : transforms) {
            transform.get(offset, matrices);
            offset += Geometry.MATRIX_SIZE;
        }
        int changed = Bindings.setPlacements(handle, first, matrices, bytes);
        if (changed < 0) {
            throw new IllegalArgumentException("Expected finite affine model placements");
        }
        if (changed > 0) {
            transformsChanged();
        }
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
        requireOpen();
        var mesh = model.primitives().get(batches.get(batch).primitive());
        Objects.checkIndex(index, mesh.vertexCount());
        return Geometry.vector(vertices(batch), index * Geometry.STRIDE, destination);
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

    public synchronized void setPose(Pose pose) {
        requireOpen();
        if (pose.model() != model) throw new IllegalArgumentException("Pose belongs to a different model");
        var commands = pose.commands();
        if (!commands.hasRemaining()) {
            resetPose();
            return;
        }
        if (commands.equals(edits)) return;
        if (staging == null || staging.capacity() < commands.remaining()) {
            staging = ByteBuffer.allocateDirect(Math.max(256, commands.capacity()));
        }
        staging.clear().put(commands).flip();
        evaluate(animation, time, staging);
        var previous = edits;
        edits = staging;
        staging = previous;
    }

    synchronized void commit(Pose pose) {
        requireOpen();
        var commands = pose.commands();
        if (pose.model() != model || !commands.isDirect()) throw new IllegalArgumentException("Expected an actor pose");
        if (!commands.hasRemaining()) {
            resetPose();
        } else if (!commands.equals(edits)) {
            evaluate(animation, time, commands);
            edits = pose.exchange(edits == null ? staging : edits);
            staging = null;
        }
        pose.clear();
    }

    public synchronized void resetPose() {
        requireOpen();
        if (edits == null) return;
        evaluate(animation, time, null);
        staging = edits;
        edits = null;
    }

    private void evaluate(int clip, double seconds) {
        evaluate(clip, seconds, edits);
    }

    private void evaluate(int clip, double seconds, ByteBuffer commands) {
        int size = commands == null ? 0 : commands.remaining();
        if (Bindings.compose(handle, clip, (float) seconds, commands, size) != 0) {
            throw new IllegalArgumentException("Invalid glTF pose for animation " + clip + " at " + seconds);
        }
        pendingBounds = dynamicBytes > 0;
        animation = clip;
        time = seconds;
        transformsChanged();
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
        int changed = Bindings.weight(handle, node, target, value, enabled ? 1 : 0);
        if (changed < 0) throw new IllegalArgumentException("Invalid morph target or weight for node " + node);
        if (changed > 0) {
            pendingBounds = true;
            revision++;
        }
    }

    synchronized void track(PunctualLights group) {
        requireOpen();
        if (lightGroups == null) lightGroups = new HashSet<>();
        lightGroups.add(group);
    }

    synchronized void untrack(PunctualLights group) {
        if (lightGroups != null) lightGroups.remove(group);
    }

    @Override
    public void close() {
        Set<PunctualLights> groups;
        synchronized (this) {
            if (handle == null) return;
            Bindings.releaseInstance(handle);
            handle = null;
            snapshot = null;
            matrices = null;
            edits = null;
            staging = null;
            vertices = null;
            vertexFrames = null;
            transformFrames = null;
            playing = false;
            groups = lightGroups;
            lightGroups = null;
        }
        if (groups != null) PunctualLights.release(groups, PunctualLights::close);
    }
}
