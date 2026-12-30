package github.micheanl.mcgltf;

import com.mojang.blaze3d.vertex.PoseStack;
import github.micheanl.mcgltf.resources.Identifiers;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import net.minecraft.client.renderer.texture.TextureManager;
import org.joml.Matrix4f;

final class Deformation implements AutoCloseable {
    private static final int VECTOR = 4 * Float.BYTES;
    private static final int HEADER = 7 * VECTOR;
    private final TextureManager manager;
    private final PoseStack origin = new PoseStack();
    private final Matrix4f local = new Matrix4f();
    private final String prefix;
    private final HashMap<Integer, Mesh> meshes = new HashMap<>();
    private Slot pose;
    private int nextId;

    private record Mesh(String path, int groups, int targets, ArrayList<Slot> slots) {}

    private static final class Table {
        private final int width;
        private final int height;
        final ByteBuffer data;

        Table(int bytes) {
            int count = Math.ceilDiv(bytes, VECTOR);
            int columns = Integer.highestOneBit((int) Math.sqrt(count)) * 2;
            int rows = Math.ceilDiv(count, columns);
            int scale = FloatTexture.PIXELS_PER_VECTOR;
            width = columns * scale;
            height = rows;
            data = ByteBuffer.allocateDirect(Math.multiplyExact(columns * VECTOR, rows)).order(ByteOrder.nativeOrder());
        }

        FloatTexture register(TextureManager manager, String path) {
            return new FloatTexture(manager, path, data, width, height);
        }
    }

    Deformation(TextureManager manager, String prefix) {
        this.manager = manager;
        this.prefix = prefix;
    }

    private Mesh mesh(ModelInstance instance, int primitive) {
        // Every instance needs pose-only evaluation, including those reusing another instance's mesh.
        var owner = instance.gpuHandle();
        var previous = meshes.get(primitive);
        if (previous != null) {
            return previous;
        }
        var output = Directory.result();
        var handle = Bindings.geometry(owner, primitive, output);
        if (handle == null) {
            throw new IllegalStateException(Directory.error(output));
        }
        try {
            var directory = new Directory(output);
            var mesh = new Mesh(prefix + "mesh/" + primitive, directory.number(), directory.number(), new ArrayList<>());
            var source = directory.buffer();
            directory.finish();
            var table = new Table(source.remaining());
            // The texture manager can reload this table after the native transfer has been released.
            table.data.put(0, source, 0, source.remaining());
            table.register(manager, mesh.path());
            meshes.put(primitive, mesh);
            return mesh;
        } finally {
            Bindings.releaseGeometry(handle);
        }
    }

    void begin() {
        pose = null;
    }

    Slot prepare(ModelInstance instance, ModelInstance.Batch batch, RenderContext context,
                 String color, boolean cull, WorldLighting lighting) {
        var mesh = mesh(instance, batch.primitive());
        // A submitted draw may run later in the frame. Never overwrite its pose.
        long frame = TextureResources.frame();
        Slot slot = null;
        for (var candidate : mesh.slots) {
            if (candidate.frame != frame) {
                slot = candidate;
                break;
            }
        }
        if (slot == null) {
            slot = new Slot(mesh, prefix + "pose/" + nextId++);
            mesh.slots.add(slot);
        }
        int map = batch.material() * Material.SIZE + Material.FACTORS * Float.BYTES;
        if (pose == null || !pose.compatible(mesh, batch.node(), instance.surfaces, map)) {
            slot.update(instance, batch, context, map, lighting);
            pose = slot;
        }
        slot.bind(frame, color, cull, pose.path, batch);
        return slot;
    }

    final class Slot {
        private final Mesh mesh;
        private final String path;
        private Table table;
        private int size;
        private int mapOffset;
        private String posePath;
        private boolean[] reversed = new boolean[0];
        private final Matrix4f transform = new Matrix4f();
        private FloatTexture texture;
        private String color;
        private boolean cull;
        private ModelInstance instance;
        private WorldLighting world;
        private long revision;
        private long frame;
        private int light;
        private int overlay;
        private float red;
        private float green;
        private float blue;
        private int node;
        private DeformedLayer layer;
        private VertexStream.Cache cache;

        Slot(Mesh mesh, String path) {
            this.mesh = mesh;
            this.path = path;
        }

        // Primitives of one node share joints and morph weights. Their UV transforms can differ.
        boolean compatible(Mesh other, int node, ByteBuffer fields, int map) {
            if (this.node != node || mesh.groups != other.groups || mesh.targets != other.targets) {
                return false;
            }
            return fields.getLong(mapOffset) == fields.getLong(map)
                    && fields.getLong(mapOffset + 8) == fields.getLong(map + 8)
                    && fields.getLong(mapOffset + 16) == fields.getLong(map + 16);
        }

        void bind(long frame, String color, boolean cull, String posePath, ModelInstance.Batch batch) {
            if (!color.equals(this.color) || cull != this.cull || !posePath.equals(this.posePath)) {
                layer = DeformedLayer.create(color, mesh.path(), posePath, cull);
                this.color = color;
                this.cull = cull;
                this.posePath = posePath;
            }
            // A reflected copy has opposite winding even when all vertex attributes are unchanged.
            boolean changed = reversed.length != batch.count();
            if (changed) {
                reversed = new boolean[batch.count()];
            }
            for (int i = 0; i < reversed.length; i++) {
                Geometry.matrix(batch.transforms(), i * Geometry.MATRIX_SIZE, local);
                boolean mirrored = local.determinant3x3() < 0;
                changed |= mirrored != reversed[i];
                reversed[i] = mirrored;
            }
            if (changed && cache != null) {
                cache.retire();
                cache = null;
            }
            this.frame = frame;
        }

        // The pose texture already contains the caller's transform.
        PoseStack origin() { return origin; }
        int copies() { return reversed.length; }
        boolean mirrored(int copy) { return reversed[copy]; }

        void update(ModelInstance owner, ModelInstance.Batch batch, RenderContext context, int map, WorldLighting lighting) {
            var matrix = context.poses().last().pose();
            if (world != lighting || owner != instance || revision != owner.revision || node != batch.node()
                    || mapOffset != map || !transform.equals(matrix)) {
                int weights = Math.ceilDiv(batch.weights().remaining(), VECTOR) * VECTOR;
                int tail = Math.addExact(HEADER + batch.palette().remaining() + weights, batch.transforms().remaining());
                int required = lighting == null ? tail : Math.addExact(tail, lighting.bytes());
                if (table == null || size < required) {
                    table = new Table(required);
                    size = required;
                    texture = null;
                }
                var data = table.data;
                var fields = owner.surfaces;
                float angle = fields.getFloat(map + 16);
                int joints = batch.palette().remaining() / Geometry.MATRIX_SIZE;
                data.clear().putFloat(mesh.groups).putFloat(mesh.targets);
                data.putFloat(joints).putFloat(fields.getFloat(map + 20));
                data.put(VECTOR, fields, map, VECTOR).position(2 * VECTOR);
                data.putFloat((float) Math.sin(angle)).putFloat((float) Math.cos(angle));
                int firstLight = lighting == null ? 0 : tail / VECTOR;
                data.putFloat(firstLight);
                matrix.get(3 * VECTOR, data);
                data.put(HEADER, batch.palette(), 0, batch.palette().remaining());
                data.put(HEADER + batch.palette().remaining(), batch.weights(), 0, batch.weights().remaining());
                data.put(tail - batch.transforms().remaining(), batch.transforms(), 0, batch.transforms().remaining());
                if (lighting != null) {
                    lighting.write(data, tail);
                }
                data.clear();
                if (texture == null) {
                    texture = table.register(manager, path);
                } else {
                    texture.update();
                }
                instance = owner;
                mapOffset = map;
                world = lighting;
                node = batch.node();
                revision = owner.revision;
                transform.set(matrix);
            }
        }

        DeformedLayer layer() { return layer; }

        VertexStream.Cache cache(int count, int light, int overlay, float red, float green, float blue) {
            if (cache == null || this.light != light || this.overlay != overlay || this.red != red
                    || this.green != green || this.blue != blue) {
                if (cache != null) {
                    cache.retire();
                }
                cache = new VertexStream.Cache(count);
                this.light = light;
                this.overlay = overlay;
                this.red = red;
                this.green = green;
                this.blue = blue;
            }
            return cache;
        }

        void close() {
            if (cache != null) {
                cache.retire();
            }
            if (table != null) {
                manager.release(Identifiers.create(path));
            }
        }
    }

    @Override
    public void close() {
        pose = null;
        for (var mesh : meshes.values()) {
            mesh.slots.forEach(Slot::close);
            manager.release(Identifiers.create(mesh.path()));
        }
        meshes.clear();
    }
}
