package github.micheanl.mcgltf;

import com.mojang.blaze3d.vertex.PoseStack;
import github.micheanl.mcgltf.Material.Channel;
import github.micheanl.mcgltf.resources.Identifiers;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import net.minecraft.client.renderer.texture.TextureManager;
import org.joml.Matrix4f;

final class Deformation implements AutoCloseable {
    private static final int VECTOR = 4 * Float.BYTES;
    private static final int ENTITY = VECTOR + Material.MAP_SIZE * Float.BYTES;
    private static final int VIEW = ENTITY + VECTOR;
    private static final int POSE = VIEW + Geometry.MATRIX_SIZE;
    private static final int HAS_EFFECTS = 1;
    private static final int HAS_LIGHTING = 2;
    private static final int POINT = 4;
    private static final int LINE = 8;
    private static final int UV_SHIFT = 4;
    private static final int LIGHTS = VECTOR;

    private final TextureManager manager;
    private final TextureStream stream = new TextureStream();
    private final float strokeRadius;
    private final int limit;
    private final long capacity;
    private final String prefix;
    private final PoseStack origin = new PoseStack();
    private record Layout(int primitive, boolean tangents) {}
    private final HashMap<Layout, Mesh> meshes = new HashMap<>();
    private final ArrayList<Illumination> lights = new ArrayList<>();
    long geometryBytes;
    long tableBytes;
    long lightingBytes;
    private Slot pose;
    private int nextId;

    private static final class Mesh {
        final Model.Mesh source;
        final Model.Topology topology;
        final ArrayList<Slot> slots = new ArrayList<>();
        String path;
        int groups;
        int targets;

        Mesh(Model.Mesh source) {
            this.source = source;
            topology = source.primitive().topology();
        }
    }

    private final class Table {
        private final int width;
        private final int height;
        final ByteBuffer data;

        Table(int bytes) {
            int count = Math.ceilDiv(bytes, VECTOR);
            int maxColumns = limit / FloatTexture.PIXELS_PER_VECTOR;
            int columns = Math.min(maxColumns, Integer.highestOneBit((int) Math.sqrt(count)) * 2);
            int rows = Math.ceilDiv(count, columns);
            width = columns * FloatTexture.PIXELS_PER_VECTOR;
            height = rows;
            data = ByteBuffer.allocateDirect(Math.multiplyExact(columns * VECTOR, rows)).order(ByteOrder.nativeOrder());
        }

        FloatTexture register(TextureManager manager, String path) {
            return new FloatTexture(manager, path, data, width, height);
        }
    }

    private final class Upload {
        final String path;
        private Table table;
        private FloatTexture texture;
        private ByteBuffer writing;
        private int capacity;
        long frame = -1;

        Upload(String path) {
            this.path = path;
        }

        ByteBuffer begin(int bytes) {
            if (capacity < bytes) {
                table = new Table(bytes);
                capacity = table.data.capacity();
                texture = null;
            }
            writing = texture == null ? table.data.clear() : stream.begin(texture.writable());
            return writing;
        }

        void publish() {
            writing.clear();
            writing = null;
            Profiling.current().incrementCounter("mcgltf.tableBytes", capacity);
            if (texture == null) {
                texture = table.register(manager, path);
                table = null;
            } else {
                stream.submit(texture);
            }
            tableBytes += capacity;
        }

        void release() {
            if (capacity > 0) {
                manager.release(Identifiers.create(path));
                capacity = 0;
                table = null;
                texture = null;
                writing = null;
            }
        }
    }

    private final class Illumination {
        private final Upload upload = new Upload(prefix + "lights/" + lights.size());
        private WorldLighting[] grids;
        private ModelInstance owner;
        private int revision;
        private int placements;

        boolean matches(ModelInstance instance, Placements copies) {
            if (instance.lightRecords() == 0 ? owner != null : owner != instance || revision != instance.lightRevision()) {
                return false;
            }
            var other = copies.lighting();
            if (grids == null || other == null) return grids == other;
            if (placements != copies.count() || grids.length != other.length) return false;
            for (int i = 0; i < grids.length; i++) {
                if (!grids[i].sameCells(other[i])) return false;
            }
            return true;
        }

        void update(ModelInstance instance, Placements copies) {
            var regions = copies.lighting();
            int count = regions == null ? 0 : regions.length;
            int headers = LIGHTS + instance.lightingBytes();
            var data = upload.begin(Math.toIntExact(headers + copies.lightingBytes()));
            data.putFloat(count).putFloat(copies.count()).putFloat(0).putFloat(instance.lightRecords());
            instance.writeLights(data.position(LIGHTS));
            int start = headers / VECTOR + count;
            for (int i = 0; i < count; i++) {
                regions[i].write(data, headers + i * VECTOR, start);
                start += regions[i].vectors();
            }
            upload.publish();
            lightingBytes += upload.capacity;
            grids = regions;
            placements = copies.count();
            owner = instance.lightRecords() == 0 ? null : instance;
            revision = instance.lightRevision();
        }
    }

    Deformation(TextureManager manager, String prefix, float strokeRadius) {
        this.strokeRadius = strokeRadius;
        this.manager = manager;
        this.prefix = prefix;
        limit = PosePipeline.textureLimit();
        capacity = (long) limit * (limit / FloatTexture.PIXELS_PER_VECTOR) * VECTOR;
    }

    private static boolean embedded(Model.Topology topology, ModelInstance.Batch batch, Material surface, boolean layered) {
        return !layered && !batch.isDynamic() && topology != Model.Topology.LINES && !surface.usesSecondaryCoordinates();
    }

    boolean supports(Model.Mesh mesh, ModelInstance instance, ModelInstance.Batch batch, Material surface,
                     Placements copies, boolean layered) {
        if (layered && mesh.coordinates().size() + 2 > LayeredMaterial.UV_SETS) return false;
        long lightSize = LIGHTS + (long) instance.lightingBytes() + copies.lightingBytes();
        long poseSize = POSE + (long) batch.palette().remaining() + ((long) copies.count() + copies.gridCount()) * Geometry.MATRIX_SIZE
                + Math.ceilDiv(batch.weights().remaining(), VECTOR) * (long) VECTOR
                + (layered ? LayeredMaterial.BYTES : Material.EFFECT_BYTES) + VECTOR;
        if (mesh.coordinates().size() >= 1 << (Float.PRECISION - UV_SHIFT) || lightSize > capacity || poseSize > capacity || lightSize / VECTOR > 1 << Float.PRECISION
                || copies.count() > 1 << Float.PRECISION) {
            return false;
        }
        int storage = layered ? mesh.tangentStorage() : mesh.storage();
        return embedded(mesh.primitive().topology(), batch, surface, layered) || storage > 0 && storage <= capacity;
    }

    private Mesh mesh(ModelInstance instance, ModelInstance.Batch batch, Material surface, boolean layered) {
        int primitive = batch.primitive();
        var mesh = meshes.computeIfAbsent(new Layout(primitive, layered), id -> new Mesh(instance.model().geometry.get(id.primitive)));
        if (embedded(mesh.topology, batch, surface, layered)) {
            return mesh;
        }
        var owner = instance.gpuHandle();
        if (mesh.path != null) {
            return mesh;
        }
        var source = instance.model().geometry.get(primitive);
        var table = new Table(layered ? source.tangentStorage() : source.storage());
        if (Bindings.writeGeometry(owner, primitive, layered ? 1 : 0, table.data, table.data.capacity()) != 0) {
            throw new IllegalStateException("Cannot fill the glTF geometry table");
        }
        Profiling.current().incrementCounter("mcgltf.geometryBytes", table.data.capacity());
        String path = prefix + (layered ? "basis/" : "mesh/") + primitive;
        table.register(manager, path);
        geometryBytes += table.data.capacity();
        mesh.path = path;
        mesh.groups = source.groups();
        mesh.targets = source.targets();
        return mesh;
    }

    void begin() {
        pose = null;
    }

    private String lighting(ModelInstance instance, Placements copies, long frame) {
        if (copies.lighting() == null && instance.lightRecords() == 0) {
            return null;
        }
        Illumination free = null;
        for (var candidate : lights) {
            if (candidate.matches(instance, copies)) {
                candidate.upload.frame = frame;
                return candidate.upload.path;
            }
            if (free == null && candidate.upload.frame != frame) {
                free = candidate;
            }
        }
        if (free == null) {
            free = new Illumination();
            lights.add(free);
        }
        free.update(instance, copies);
        free.upload.frame = frame;
        return free.upload.path;
    }

    Slot prepare(ModelInstance instance, ModelInstance.Batch batch, RenderContext context, Material surface,
                 String color, Textures textures, Placements copies, LayeredMaterial material) {
        var mesh = mesh(instance, batch, surface, material != null);
        long frame = TextureResources.frame();
        Slot slot = null;
        for (var candidate : mesh.slots) {
            if (candidate.upload.frame != frame) {
                slot = candidate;
                break;
            }
        }
        if (slot == null) {
            slot = new Slot(mesh, prefix + "pose/" + nextId++);
            mesh.slots.add(slot);
        }
        var lighting = surface.isUnlit() ? null : lighting(instance, copies, frame);
        boolean lit = lighting != null;
        if (pose == null || pose.lit != lit || !Objects.equals(material, pose.material)
                || !pose.compatible(mesh, batch.node(), surface, copies)) {
            slot.update(instance, batch, context, surface, lit, copies, material);
            pose = slot;
        }
        var model = instance.model();
        String geometry = mesh.path == null ? color : mesh.path;
        if (!lit) lighting = color;
        boolean cull = mesh.topology == Model.Topology.TRIANGLES && !surface.isDoubleSided();
        var inputs = material != null ? material.inputs(geometry, pose.upload.path, lighting, cull)
                : new LayerTextures(color, geometry, pose.upload.path, lighting, List.of(
                    textures.map(model, surface, Channel.EMISSIVE, surface.emits(), color),
                    textures.map(model, surface, Channel.TRANSMISSION, surface.transmissionWeight() > 0, color),
                    textures.map(model, surface, Channel.OCCLUSION, surface.occluded(), color)),
                    cull, surface.blended() && DeformedLayer.OIT.getAsBoolean(), MaterialProgram.DEFORM);
        slot.bind(frame, inputs, copies);
        return slot;
    }

    final class Slot {
        private final Mesh mesh;
        private final Upload upload;
        private final Matrix4f transform = new Matrix4f();
        private boolean reversed;
        private int templates;
        private Placements order;
        private LayerTextures inputs;
        private LayeredMaterial material;
        private boolean lit;
        private boolean effects;
        private int base;
        private ModelInstance instance;
        private long revision;
        private int light;
        private int overlay;
        private int node;
        private DeformedLayer layer;
        private VertexStream.Cache cache;
        private Model.Mesh geometry;
        private int colors;

        Slot(Mesh mesh, String path) {
            this.mesh = mesh;
            upload = new Upload(path);
        }

        boolean compatible(Mesh other, int node, Material surface, Placements copies) {
            if (!copies.samePose(order) || this.node != node || mesh.topology != other.topology
                    || mesh.groups != other.groups || mesh.targets != other.targets
                    || mesh.source != other.source && (!mesh.source.coordinates().isEmpty() || !other.source.coordinates().isEmpty())) {
                return false;
            }
            if (base == surface.base()) {
                return true;
            }
            return !effects && !surface.hasParameters() && surface.sharesCoordinates(base);
        }

        void bind(long frame, LayerTextures inputs, Placements copies) {
            if (!inputs.equals(this.inputs)) {
                layer = DeformedLayer.create(inputs);
                this.inputs = inputs;
            }
            int count = Instancing.configure(layer.type(), copies.count()) ? 1 : copies.count();
            if (cache != null && (templates != count || reversed != copies.reversed())) {
                cache.retire();
                cache = null;
            }
            reversed = copies.reversed();
            templates = count;
            upload.frame = frame;
        }

        PoseStack origin() { return origin; }
        int templates() { return templates; }
        boolean mirrored() { return reversed; }
        boolean oit() { return inputs.oit(); }
        MaterialProgram program() { return inputs.program(); }

        void update(ModelInstance owner, ModelInstance.Batch batch, RenderContext context, Material surface,
                    boolean lit, Placements copies, LayeredMaterial material) {
            var matrix = context.poses().last().pose();
            if (copies.samePose(order) && owner == instance && revision == owner.revision && node == batch.node()
                    && base == surface.base() && this.lit == lit && light == context.light()
                    && overlay == context.overlay() && transform.equals(matrix) && Objects.equals(this.material, material)) {
                order = copies;
                return;
            }
            int weights = Math.ceilDiv(batch.weights().remaining(), VECTOR) * VECTOR;
            boolean extra = material != null || surface.hasParameters();
            int stroke = switch (mesh.topology) {
                case POINTS -> POINT;
                case LINES -> LINE;
                case TRIANGLES -> 0;
            };
            int parameters = POSE + (material != null ? LayeredMaterial.BYTES : extra ? Material.EFFECT_BYTES : 0);
            int palette = stroke == 0 ? parameters : parameters + VECTOR;
            int paletteEnd = Math.addExact(palette, batch.palette().remaining());
            int transforms = Math.addExact(paletteEnd, weights);
            var data = upload.begin(Math.addExact(transforms, (copies.count() + copies.gridCount()) * Geometry.MATRIX_SIZE));
            int joints = batch.palette().remaining() / Geometry.MATRIX_SIZE;
            int flags = (extra ? HAS_EFFECTS : 0) | (lit ? HAS_LIGHTING : 0) | stroke;
            flags |= Math.ceilDiv(mesh.source.coordinates().size(), 2) << UV_SHIFT;
            data.putFloat(mesh.groups).putFloat(mesh.targets).putFloat(joints).putFloat(flags);
            if (material == null) {
                surface.writeTransform(data, Channel.BASE_COLOR, true, mesh.source);
            } else {
                data.putFloat(surface.channels()).putFloat(mesh.source.coordinates().size() + 2);
            }
            data.position(ENTITY);
            data.putFloat(context.light() & 0xffff).putFloat(context.light() >>> 16);
            data.putFloat(context.overlay() & 0xffff).putFloat(context.overlay() >>> 16);
            matrix.get(VIEW, data);
            if (material != null) {
                material.write(data.position(POSE), surface, mesh.source);
            } else if (extra) {
                surface.writeEffects(data.position(POSE), mesh.source, batch.node());
            }
            if (stroke != 0) {
                data.putFloat(parameters, strokeRadius);
            }
            data.put(palette, batch.palette(), 0, batch.palette().remaining());
            data.put(paletteEnd, batch.weights(), 0, batch.weights().remaining());
            copies.write(data, transforms, batch.transforms());
            upload.publish();
            instance = owner;
            order = copies;
            base = surface.base();
            node = batch.node();
            revision = owner.revision;
            this.lit = lit;
            this.material = material;
            light = context.light();
            overlay = context.overlay();
            effects = extra;
            transform.set(matrix);
        }

        DeformedLayer layer() { return layer; }

        VertexStream.Cache cache(int count, Model.Mesh source, int colorSet) {
            if (cache != null && (geometry != source || colors != colorSet)) {
                cache.retire();
                cache = null;
            }
            if (cache == null) {
                cache = new VertexStream.Cache(count);
                geometry = source;
                colors = colorSet;
            }
            return cache;
        }

        void close() {
            if (cache != null) {
                cache.retire();
            }
            upload.release();
        }
    }

    @Override
    public void close() {
        begin();
        stream.close();
        lights.forEach(light -> light.upload.release());
        lights.clear();
        for (var mesh : meshes.values()) {
            mesh.slots.forEach(Slot::close);
            if (mesh.path != null) {
                manager.release(Identifiers.create(mesh.path));
            }
        }
        meshes.clear();
    }
}
