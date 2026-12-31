package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import github.micheanl.mcgltf.Material.AlphaMode;
import github.micheanl.mcgltf.Material.Channel;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3f;

public final class ModelRenderer implements AutoCloseable {
    public enum Transparency { SHADER_PACK, GAME_OIT, HASHED_COVERAGE }

    public record Capabilities(Transparency transparency, boolean materialLayers, boolean emitters,
                               boolean bulkVertices, int persistentBytes, int textureLimit) {}

    public static Capabilities capabilities() {
        RenderSystem.assertOnRenderThread();
        boolean shaders = ShaderPacks.active();
        var transparency = shaders ? Transparency.SHADER_PACK : DeformedLayer.OIT.getAsBoolean()
                ? Transparency.GAME_OIT : Transparency.HASHED_COVERAGE;
        return new Capabilities(transparency, shaders && (ShaderPacks.adapter() != null || WorldMaterials.available()),
                WorldLighting.supportsEmitters(), Integrations.bulkVertices(), TextureStream.persistentLimit(),
                PosePipeline.textureLimit());
    }

    public record Statistics(long frame, long submissions, long copies, long templates, long lightVolumes,
                             long geometryBytes, long poseBytes, long lightingBytes, long pbrBakes) {}

    enum Pass { OPAQUE, TWO_SIDED, BLENDED, UNLIT, EMISSION }

    public enum Picking { MODEL, NODE, INDEXED }

    @FunctionalInterface
    public interface Picker {
        void pick(List<Integer> nodes, Runnable submit);
    }

    private record Part(int node, int primitive) {}
    private record Region(int node, Model.Mesh mesh) {}

    private static final class Partition {
        final List<Region> groups;
        private final boolean[] excluded;
        private Model.Mesh visible;

        Partition(Model.Mesh source, List<Region> groups) {
            this.groups = groups;
            excluded = new boolean[groups.size()];
            visible = source;
        }

        Model.Mesh visible(ModelInstance instance) {
            boolean changed = false;
            int length = 0;
            for (int i = 0; i < groups.size(); i++) {
                var group = groups.get(i);
                boolean masked = instance.masked(group.node);
                changed |= masked != excluded[i];
                excluded[i] = masked;
                if (!masked) length += group.mesh.indices().remaining();
            }
            if (!changed) return visible;
            visible = null;
            if (length != 0) {
                var indices = IntBuffer.allocate(length);
                for (int i = 0; i < groups.size(); i++) {
                    if (!excluded[i]) indices.put(groups.get(i).mesh.indices().duplicate());
                }
                visible = groups.getFirst().mesh.subset(indices.flip());
            }
            return visible;
        }
    }

    private static final float[] NO_TRANSFORMS = new float[0];
    private static final float DEFAULT_STROKE_WIDTH = 0.01f;
    static final int CACHE_BYTES = 16 << 20;
    private static final AtomicLong NEXT_ID = new AtomicLong();
    private static final int FULL_BRIGHT = Lightmap.FULL_BRIGHT;
    private static final int[] SRGB = colors();

    private final Model model;
    private final ShaderFormat format;
    private final float strokeRadius;
    private final Textures textures;
    private final Deformation deformation;
    interface GeometryBuffer extends VertexStream.Resident {
        boolean submit(RenderContext context, Draw draw);
        default void beginBatch() {}
        default void flushBatch() {}
        default void endBatch() {}
    }
    private GeometryBuffer geometry;
    private MeshShader meshShader;
    private final Placements.Selection selection = new Placements.Selection();
    private final Map<Part, Partition> regions = new HashMap<>();
    private final WorldLighting.Cache lightCache = new WorldLighting.Cache();
    private boolean posed;
    private ArrayList<Draw> draws = new ArrayList<>();
    private ArrayList<Draw> previous = new ArrayList<>();
    private ModelInstance current;
    private WorldLighting world;
    private long revision;
    private long submissions;
    private long submittedCopies;
    private long submittedTemplates;
    private int budget;
    private int light;
    private int overlay;
    private boolean usingShaders;
    private boolean layering;
    private ShaderPacks.Adapter adapter;
    private volatile boolean closed;

    public synchronized Statistics statistics() {
        return new Statistics(TextureResources.frame(), submissions, submittedCopies, submittedTemplates,
                lightCache.captures, deformation.geometryBytes, deformation.tableBytes - deformation.lightingBytes,
                deformation.lightingBytes, textures.pbrBakes);
    }

    ShaderFormat format() { return format; }

    public ModelRenderer(Model model) {
        this(model, ShaderFormat.LAB_PBR);
    }

    public ModelRenderer(Model model, ShaderFormat format) {
        this(model, format, DEFAULT_STROKE_WIDTH);
    }

    public ModelRenderer(Model model, ShaderFormat format, float strokeWidth) {
        RenderSystem.assertOnRenderThread();
        if (!Float.isFinite(strokeWidth) || strokeWidth <= 0) {
            throw new IllegalArgumentException("Stroke width must be positive and finite");
        }
        strokeRadius = strokeWidth * 0.5f;
        this.model = model;
        this.format = format;
        String prefix = "model/" + NEXT_ID.getAndIncrement() + "/";
        var manager = Minecraft.getInstance().getTextureManager();
        textures = new Textures(manager, prefix, Objects.requireNonNull(format));
        deformation = new Deformation(manager, prefix, strokeRadius);
        model.requireOpen();
    }

    private static int[] colors() {
        var values = new int[4097];
        for (int i = 0; i < values.length; i++) {
            double linear = i / 4096.0;
            double srgb = linear <= 0.0031308 ? linear * 12.92 : 1.055 * Math.pow(linear, 1.0 / 2.4) - 0.055;
            values[i] = (int) Math.round(srgb * 255);
        }
        return values;
    }

    private static int color(float factor, int component) {
        return SRGB[Math.clamp(Math.round(factor * component * (4096f / 65535)), 0, 4096)];
    }

    private static int tint(float red, float green, float blue, float alpha, long rgba) {
        return Math.clamp(Math.round(alpha * ((rgba >>> 48) / 257f)), 0, 255) << 24
                | color(red, (int) rgba & 65535) << 16 | color(green, (int) (rgba >>> 16) & 65535) << 8
                | color(blue, (int) (rgba >>> 32) & 65535);
    }

    public void renderWorld(ModelInstance instance, RenderContext context, Level level, BlockPos position) {
        if (LightSources.current(level).palette() == null) {
            render(instance, context.withLight(WorldLighting.sample(level, position)));
        } else {
            renderWorld(instance, context, WorldLighting.capture(level, position, position, new Matrix4d()));
        }
    }

    public void renderWorld(ModelInstance instance, RenderContext context, Level level, Vec3 camera, Matrix4dc modelToWorld) {
        var relative = new Matrix4d(modelToWorld).translateLocal(-camera.x, -camera.y, -camera.z);
        var poses = context.poses();
        poses.pushPose();
        try {
            poses.mulPose(new Matrix4f().set(relative));
            renderWorld(instance, context, level, modelToWorld);
        } finally {
            poses.popPose();
        }
    }

    public void renderWorld(ModelInstance instance, RenderContext context, Level level, Matrix4dc modelToWorld) {
        var client = Minecraft.getInstance();
        var frustum = client.level == level && !ShaderPacks.active() ? Visibility.current(client) : null;
        renderWorld(instance, context, level, modelToWorld, frustum);
    }

    public synchronized void renderWorld(ModelInstance instance, RenderContext context, Level level,
                                         Matrix4dc modelToWorld, Frustum frustum) {
        requireOwner(instance);
        instance.withPose(() -> {
            instance.measure();
            int samples = (int) Math.max(8, CACHE_BYTES / Integer.BYTES / Math.max(1, instance.placements));
            lightCache.begin(level, modelToWorld, samples);
            submitPose(instance, context, null, new Placements.View(level, modelToWorld, frustum, lightCache));
        });
    }

    public void renderWorld(ModelInstance instance, RenderContext context, Level level, AABB bounds, Matrix4dc modelToWorld) {
        renderWorld(instance, context, WorldLighting.capture(level, bounds, modelToWorld));
    }

    public void renderWorld(ModelInstance instance, RenderContext context, WorldLighting lighting) {
        if (lighting.uniform()) {
            render(instance, context.withLight(lighting.first()));
        } else {
            submit(instance, context, lighting);
        }
    }

    public void render(ModelInstance instance, RenderContext context) {
        submit(instance, context, null);
    }

    // A host picker consumes ordinary entity vertices, including the current skin and morph pose.
    public synchronized void pick(ModelInstance instance, RenderContext context, Picking mode, Picker picker) {
        requireOwner(instance);
        instance.withPose(() -> {
            var ids = new LinkedHashMap<Integer, Integer>();
            var sections = new LinkedHashMap<Integer, List<Draw>>();
            boolean indexed = mode == Picking.INDEXED && model.nodes().size() <= Short.MAX_VALUE + 1;
            boolean separate = !indexed && mode != Picking.MODEL;
            for (int i = 0; i < instance.batches.size(); i++) {
                var batch = instance.batches.get(i);
                if (!instance.isMeshVisible(batch.node()) || batch.count() == 0) continue;
                List<Region> groups;
                if (mode == Picking.MODEL) {
                    var mesh = visibleMesh(instance, i);
                    if (mesh == null) continue;
                    groups = List.of(new Region(batch.node(), mesh));
                } else {
                    groups = partition(instance, i).groups;
                }
                var copies = new Placements(batch.count(), null, false, null, 0);
                var transforms = instance.transformsForDraw(i, copies);
                var vertices = batch.isDynamic() ? instance.verticesForDraw(i) : model.geometry.get(batch.primitive()).vertices();
                var surface = instance.surface(batch.material());
                var texture = textures.vanilla(model, surface, Channel.BASE_COLOR, false);
                var mesh = model.geometry.get(batch.primitive());
                var paint = Paint.capture(mesh, surface, Channel.BASE_COLOR, false);
                var pass = surface.isDoubleSided() ? Pass.TWO_SIDED : Pass.OPAQUE;
                for (var region : groups) {
                    if (instance.masked(region.node)) continue;
                    // The picker reads a region offset from UV2.x, independent of the world's light.
                    int offset = indexed ? ids.computeIfAbsent(region.node, key -> ids.size()) : 0;
                    var draw = new Draw(i, null, texture, pass, this, instance, region.mesh, vertices, transforms,
                            mesh.color(instance.colorSet()), paint, offset, context.overlay(), null, copies, null);
                    sections.computeIfAbsent(separate ? region.node : 0, key -> new ArrayList<>()).add(draw);
                }
            }
            long frame = TextureResources.frame();
            long version = instance.revision;
            for (var section : sections.entrySet()) {
                var nodes = separate ? List.of(section.getKey()) : List.copyOf(ids.keySet());
                var group = section.getValue();
                picker.pick(nodes, () -> group.getFirst().whileOpen(() -> {
                    if (frame == TextureResources.frame() && version == instance.revision) group.forEach(context::submit);
                }));
            }
        });
    }

    private Model.Mesh visibleMesh(ModelInstance instance, int index) {
        var batch = instance.batches.get(index);
        return instance.hasMaskedParts(batch) ? partition(instance, index).visible(instance)
                : model.geometry.get(batch.primitive());
    }

    private Partition partition(ModelInstance instance, int index) {
        var batch = instance.batches.get(index);
        var part = new Part(batch.node(), batch.primitive());
        return regions.computeIfAbsent(part, key -> split(instance, index));
    }

    private Partition split(ModelInstance instance, int index) {
        var batch = instance.batches.get(index);
        var mesh = model.geometry.get(batch.primitive());
        if (!batch.palette().hasRemaining()) return new Partition(mesh, List.of(new Region(batch.node(), mesh)));
        int joints = batch.palette().remaining() / Geometry.MATRIX_SIZE;
        int entries = 1 + 2 * (joints + 1) + mesh.indices().remaining();
        var data = ByteBuffer.allocateDirect(Math.multiplyExact(entries, Integer.BYTES)).order(ByteOrder.nativeOrder());
        if (Bindings.writePicking(instance.gpuHandle(), index, data, data.capacity()) != 0) {
            throw new IllegalStateException("Cannot map primitives to joints for batch " + index);
        }
        var buffer = data.asReadOnlyBuffer().order(data.order()).asIntBuffer();
        int count = buffer.get();
        var groups = new ArrayList<Region>(count);
        for (int i = 0; i < count; i++) {
            int node = buffer.get();
            int length = buffer.get();
            var indices = buffer.slice(buffer.position(), length);
            buffer.position(buffer.position() + length);
            groups.add(new Region(node, mesh.subset(indices)));
        }
        return new Partition(mesh, groups);
    }

    private synchronized void submit(ModelInstance instance, RenderContext context, WorldLighting lighting) {
        requireOwner(instance);
        instance.withPose(() -> submitPose(instance, context, lighting, null));
    }

    private void requireOwner(ModelInstance instance) {
        if (closed || instance.model() != model) {
            throw new IllegalStateException("Renderer must own the instance's model and be open");
        }
    }

    private void submitPose(ModelInstance instance, RenderContext context, WorldLighting lighting, Placements.View view) {
        var recording = Recording.current();
        var before = recording == null ? null : statistics();
        long start = recording == null ? 0 : System.nanoTime();
        boolean active = ShaderPacks.active();
        var selected = active ? ShaderPacks.adapter() : null;
        boolean physical = active && selected == null && WorldMaterials.available();
        if (view != null || posed || current != instance || revision != instance.revision || active != usingShaders || selected != adapter
                || layering != physical
                || (world != lighting && (world == null || !world.matches(lighting)))
                || light != context.light() || overlay != context.overlay()) {
            current = null;
            var reusable = previous;
            previous = draws;
            draws = reusable;
            budget = CACHE_BYTES;
            if (usingShaders && !active) {
                textures.clearShaders();
            }
            usingShaders = active;
            layering = physical;
            adapter = selected;
            world = lighting;
            posed = view != null;
            var profiler = Profiling.current();
            profiler.push("mcgltf.prepare");
            try {
                prepare(instance, context, view);
                profiler.incrementCounter("mcgltf.batches", draws.size());
            } finally {
                profiler.pop();
                retire(previous);
            }
            current = instance;
            revision = instance.revision;
            light = context.light();
            overlay = context.overlay();
        }
        if (geometry != null) geometry.beginBatch();
        if (meshShader != null) meshShader.beginBatch();
        try {
            for (var draw : draws) {
                submitDraw(context, draw);
                submissions++;
                submittedCopies += draw.copies.count();
                submittedTemplates += draw.pose == null ? draw.copies.count() : draw.pose.templates();
            }
        } finally {
            if (meshShader != null) meshShader.endBatch();
            if (geometry != null) geometry.endBatch();
        }
        if (recording != null) {
            recording.capture(instance, context, format, strokeRadius * 2, draws, usingShaders,
                    before, statistics(), System.nanoTime() - start);
        }
    }

    private void submitDraw(RenderContext context, Draw draw) {
        if (draw.pose != null && draw.pose.program().physical()) {
            if (meshShader != null) meshShader.flushBatch();
            if (geometry != null) geometry.flushBatch();
            WorldMaterials.submit(draw, context);
            return;
        }
        if (usingShaders && adapter == null && draw.pose == null && PackScene.encoding() != null
                && !ShaderPacks.shadowPass() && MeshShader.available()) {
            if (geometry != null) geometry.flushBatch();
            if (meshShader == null) {
                meshShader = new MeshShader();
                meshShader.beginBatch();
            }
            if (meshShader.submit(context, draw, textures)) return;
        } else if (meshShader != null) {
            meshShader.flushBatch();
        }
        context.submit(draw);
    }

    boolean indexed(RenderContext context, Draw draw, java.util.function.Supplier<GeometryBuffer> factory) {
        if (!usingShaders || adapter != null || draw.pose != null || draw.vertices != draw.mesh.vertices()
                || draw.mesh.primitive().topology() != Model.Topology.TRIANGLES || draw.rows != null
                || (draw.pass == Pass.BLENDED && draw.copies.count() != 1)) {
            if (geometry != null) geometry.flushBatch();
            return false;
        }
        if (geometry == null) {
            geometry = factory.get();
            geometry.beginBatch();
        }
        return geometry.submit(context, draw);
    }

    synchronized void replay(ModelInstance instance, RenderContext context, List<Recording.Group> groups) {
        requireOwner(instance);
        instance.withPose(() -> {
            current = null;
            retire(draws);
            boolean shaders = ShaderPacks.active();
            if (usingShaders && !shaders) textures.clearShaders();
            usingShaders = shaders;
            adapter = shaders ? ShaderPacks.adapter() : null;
            layering = shaders && adapter == null && WorldMaterials.available();
            budget = CACHE_BYTES;
            deformation.begin();
            for (var group : groups) {
                int index = group.batch();
                var mesh = visibleMesh(instance, index);
                if (mesh == null) continue;
                var surface = instance.surface(instance.batches.get(index).material());
                boolean custom = usingShaders ? layered(surface, mesh.primitive()) : group.deformed();
                prepareGroup(instance, context, mesh, index, surface, custom, group.copies());
            }
            for (var draw : draws) submitDraw(context, draw);
        });
    }

    private static void retire(ArrayList<Draw> batch) {
        for (var draw : batch) {
            if (draw != null && draw.pose == null && draw.cache != null) {
                draw.cache.retire();
            }
        }
        batch.clear();
    }

    private void prepare(ModelInstance instance, RenderContext context, Placements.View view) {
        deformation.begin();
        boolean mirrored = context.poses().last().pose().determinant3x3() < 0;
        boolean animate = instance.dynamicBytes >= VertexStream.MIN_ALLOCATION;
        boolean lit = view != null || world != null || instance.lightRecords() != 0;
        for (int i = 0; i < instance.batches.size(); i++) {
            var batch = instance.batches.get(i);
            if (!instance.isMeshVisible(batch.node())) {
                continue;
            }
            var surface = instance.surface(batch.material());
            var primitive = model.primitives().get(batch.primitive());
            boolean triangles = primitive.topology() == Model.Topology.TRIANGLES;
            boolean custom = usingShaders ? layered(surface, primitive)
                    : batch.count() > 1 || !triangles || lit || surface.needsShading()
                    || surface.textureIndex(Channel.BASE_COLOR) >= 0 || animate && batch.isDynamic();
            selection.select(batch, view, world, !surface.isUnlit(), custom && triangles, mirrored, triangles ? 0 : strokeRadius);
            var front = selection.group(false);
            var back = selection.group(true);
            if (front == null && back == null) {
                continue;
            }
            var mesh = visibleMesh(instance, i);
            if (mesh == null) continue;
            // Line shaders address the original pair of endpoints by their index in the stream.
            if (primitive.topology() == Model.Topology.LINES && mesh.primitive() != primitive) custom = false;
            if (front != null) {
                prepareGroup(instance, context, mesh, i, surface, custom, front);
            }
            if (back != null) {
                prepareGroup(instance, context, mesh, i, surface, custom, back);
            }
        }
    }

    private boolean layered(Material surface, Model.Primitive primitive) {
        return layering && !surface.isUnlit() && primitive.topology() == Model.Topology.TRIANGLES
                && (surface.layered() || WorldMaterials.allSurfaces());
    }

    private void prepareGroup(ModelInstance instance, RenderContext context, Model.Mesh mesh, int index,
                              Material surface, boolean custom, Placements copies) {
        var batch = instance.batches.get(index);
        boolean physical = custom && layered(surface, mesh.primitive());
        boolean gpu = custom && deformation.supports(mesh, instance, batch, surface, copies, physical);
        LayeredMaterial material = null;
        if (gpu && physical) {
            var atlas = textures.atlas(instance, batch.material());
            gpu = atlas != null;
            if (gpu) material = WorldMaterials.material(atlas, surface);
        }
        var packed = material != null ? material.atlas()
                : usingShaders && !surface.isUnlit() ? textures.shader(instance, index, adapter) : null;
        var transforms = gpu ? NO_TRANSFORMS : instance.transformsForDraw(index, copies);
        var vertices = !gpu && batch.isDynamic() ? instance.verticesForDraw(index) : mesh.vertices();
        var pass = surface.isUnlit() ? Pass.UNLIT : surface.blended() ? Pass.BLENDED
                : !surface.isDoubleSided() ? Pass.OPAQUE : Pass.TWO_SIDED;
        add(index, instance, context, mesh, vertices, transforms, surface, pass, packed, gpu ? batch : null, copies, material);
        if (material != null && WorldMaterials.casters() != null) {
            var base = textures.vanilla(model, surface, Channel.BASE_COLOR, false);
            var shadow = new Draw(index, null, base, pass, this, instance, mesh,
                    batch.isDynamic() ? instance.verticesForDraw(index) : mesh.vertices(),
                    instance.transformsForDraw(index, copies), mesh.color(instance.colorSet()),
                    Paint.capture(mesh, surface, Channel.BASE_COLOR, false), context.light(), context.overlay(),
                    null, new Placements(copies.count(), copies.indices(), copies.reversed(), null, 0), null);
            WorldMaterials.casters().submit(context, shadow);
        }
        if (!gpu && !usingShaders && surface.emits()) {
            add(index, instance, context, mesh, vertices, transforms, surface, Pass.EMISSION, null, null, copies, null);
        }
    }

    private void add(int batchIndex, ModelInstance instance, RenderContext context, Model.Mesh mesh, ByteBuffer vertices, float[] transforms,
                     Material surface, Pass pass, Textures.Texture<?> packed, ModelInstance.Batch batch, Placements copies,
                     LayeredMaterial material) {
        boolean emission = pass == Pass.EMISSION;
        var channel = emission ? Channel.EMISSIVE : Channel.BASE_COLOR;
        var texture = packed != null ? packed : textures.vanilla(model, surface, channel, batch != null);
        Deformation.Slot pose = null;
        if (batch != null) {
            posed = true;
            pose = deformation.prepare(instance, batch, context, surface, texture.path, textures, copies, material);
        }
        int group = switch (mesh.primitive().topology()) {
            case TRIANGLES -> 3;
            case LINES -> 2;
            case POINTS -> 1;
        };
        int templates = pose == null ? copies.count() : pose.templates();
        var profiler = Profiling.current();
        profiler.incrementCounter("mcgltf.visibleCopies", copies.count());
        profiler.incrementCounter("mcgltf.templates", templates);
        long size = (long) templates * (mesh.primitive().indexCount() / group) * 4;
        int stride = usingShaders ? VertexStream.MAX_STRIDE : VertexStream.STRIDE;
        long bytes = Math.max(VertexStream.MIN_ALLOCATION, size * stride);
        boolean fullBright = pose == null && (emission || pass == Pass.UNLIT);
        int packedLight = fullBright ? FULL_BRIGHT : context.light();
        var paint = pose == null ? Paint.capture(mesh, surface, channel, packed != null) : null;
        VertexStream.Cache cache = null;
        if (size > 0 && bytes <= budget && (pose != null || group == 3 && vertices == mesh.vertices() && instance.animation() == -1)) {
            budget -= (int) bytes;
            if (pose != null) {
                cache = pose.cache((int) size, mesh, instance.colorSet());
            } else {
                int index = draws.size();
                var old = index < previous.size() ? previous.get(index) : null;
                if (old != null && old.pose == null && old.mesh == mesh && old.cache != null && old.pass == pass
                        && old.colors == mesh.color(instance.colorSet())
                        && old.light == packedLight && old.overlay == context.overlay() && paint.equals(old.paint)
                        && Arrays.equals(transforms, old.transforms) && WorldLighting.same(copies.lighting(), old.copies.lighting())) {
                    cache = old.cache;
                    previous.set(index, null);
                } else {
                    cache = new VertexStream.Cache((int) size);
                }
            }
        }
        draws.add(new Draw(batchIndex, cache, texture, pass, this, instance, mesh, vertices, transforms,
                mesh.color(instance.colorSet()), paint, packedLight, context.overlay(), pose, copies, null));
    }

    record Paint(float red, float green, float blue, float alpha, boolean vertexAlpha, int color,
                         float u, float v, float scaleU, float scaleV, float sin, float cos, int uvOffset, ByteBuffer extra) {
        static Paint capture(Model.Mesh mesh, Material surface, Channel channel, boolean packed) {
            boolean emission = channel == Channel.EMISSIVE;
            boolean blend = surface.alphaMode() == AlphaMode.BLEND;
            float alpha = blend ? surface.alpha() : 1;
            if (!packed) {
                alpha *= 1 - Math.clamp(surface.transmissionWeight(), 0, 1);
            }
            float red = surface.tint(0, emission);
            float green = surface.tint(1, emission);
            float blue = surface.tint(2, emission);
            var uv = surface.coordinates(channel);
            int slot = mesh.slot(uv.uvSet());
            int offset = slot < 0 ? -1 : slot == 0 ? Geometry.UV : Geometry.SECONDARY_UV;
            var extra = slot < 2 ? null : mesh.coordinates().get(slot - 2).data();
            return new Paint(red, green, blue, alpha, blend, tint(red, green, blue, alpha, -1L),
                    uv.offsetU(), uv.offsetV(), uv.scaleU(), uv.scaleV(),
                    (float) Math.sin(uv.rotation()), (float) Math.cos(uv.rotation()),
                    offset, extra);
        }

        int color(long rgba) {
            return rgba == -1L ? color : tint(red, green, blue, alpha, vertexAlpha ? rgba : rgba | 0xffff000000000000L);
        }
    }

    record Rows(int[] indices, int instances) {}

    record Draw(int batchIndex, VertexStream.Cache cache, Textures.Texture<?> texture, Pass pass, ModelRenderer renderer,
                ModelInstance instance, Model.Mesh mesh, ByteBuffer vertices, float[] transforms, ByteBuffer colors, Paint paint,
                int light, int overlay, Deformation.Slot pose, Placements copies, Rows rows) {
        Draw subset(int[] indices) {
            if (indices.length == copies.count()) return this;
            Arrays.sort(indices);
            boolean consecutive = indices[indices.length - 1] - indices[0] + 1 == indices.length;
            int instances = consecutive && pose.templates() == 1 ? indices.length : 1;
            // Row addresses are part of the vertex stream. A subset cannot replay the whole mesh template.
            return new Draw(batchIndex, null, texture, pass, renderer, instance, mesh, vertices, transforms, colors,
                    paint, light, overlay, pose, copies, new Rows(indices, instances));
        }

        void whileOpen(Runnable action) {
            synchronized (instance) {
                if (!renderer.closed && !instance.isClosed()) {
                    action.run();
                }
            }
        }

        void emit(PoseStack.Pose pose, VertexConsumer target) {
            whileOpen(() -> writeVertices(pose, target));
        }

        private void writeVertices(PoseStack.Pose pose, VertexConsumer target) {
            VertexStream stream = cache != null && !cache.retired() && !Integrations.batching()
                    && target instanceof VertexStream writer ? writer : null;
            int start = stream == null ? -1 : stream.completedVertices();
            byte[] cached = start >= 0 ? cache.lookup(stream, pose) : null;
            if (start == 0 && stream instanceof VertexStream.Recorder builder) {
                builder.capture(cache);
            }
            if (cached != null && stream.entityStride() == VertexStream.STRIDE) {
                stream.appendQuads(cached);
                return;
            }
            try (var output = VertexOutput.open(target)) {
                if (this.pose != null) {
                    template(output);
                } else {
                    writeTransformed(pose, output, stream, cached);
                }
                output.finish();
            }
            if (start >= 0 && cached == null) {
                cache.record(stream, start);
            }
        }

        private void writeTransformed(PoseStack.Pose pose, VertexOutput target, VertexStream stream, byte[] cached) {
            var matrix = new Matrix4f();
            var grid = copies.lighting() == null || pass == Pass.EMISSION ? null : new Matrix4f();
            var basis = new Matrix3f();
            var position = new Vector3f();
            var normal = new Vector3f();
            var ids = mesh.indices();
            boolean mirrored = pose.pose().determinant3x3() < 0;
            // Iris finishes a quad when the next vertex starts. Leave the last quad to it.
            int first = cached == null ? 0 : transforms.length - 16;
            for (int offset = first; offset < transforms.length; offset += 16) {
                matrix.set(transforms, offset);
                WorldLighting lighting = null;
                if (grid != null) {
                    lighting = copies.grid(offset / 16);
                    lighting.transform(matrix, grid);
                }
                float determinant = matrix.determinant3x3();
                boolean reverse = mirrored != (determinant < 0);
                if (determinant == 0) {
                    matrix.cofactor3x3(basis);
                } else {
                    matrix.normal(basis);
                }
                basis.mulLocal(pose.normal());
                matrix.mulLocal(pose.pose());
                if (!basis.isFinite()) {
                    matrix.cofactor3x3(basis);
                    reverse = false;
                }
                switch (mesh.primitive().topology()) {
                    case TRIANGLES -> {
                        for (int i = cached == null ? 0 : ids.limit() - 3; i < ids.limit(); i += 3) {
                            int a = ids.get(i) * Geometry.STRIDE;
                            int b = ids.get(i + (reverse ? 2 : 1)) * Geometry.STRIDE;
                            int c = ids.get(i + (reverse ? 1 : 2)) * Geometry.STRIDE;
                            vertex(target, a, matrix, basis, grid, lighting, position, normal, 0, 0);
                            if (cached != null) {
                                stream.appendQuads(cached);
                            }
                            vertex(target, b, matrix, basis, grid, lighting, position, normal, 0, 0);
                            vertex(target, c, matrix, basis, grid, lighting, position, normal, 0, 0);
                            vertex(target, c, matrix, basis, grid, lighting, position, normal, 0, 0);
                        }
                    }
                    case LINES, POINTS -> strokes(target, matrix, basis, grid, lighting, position, normal);
                }
            }
        }

        private void template(VertexOutput target) {
            var indices = mesh.indices();
            int count = rows == null ? pose.templates() : rows.indices.length / rows.instances;
            for (int i = 0; i < count; i++) {
                int copy = rows == null ? i : rows.indices[i];
                if (mesh.primitive().topology() != Model.Topology.TRIANGLES) {
                    strokeTemplate(target, indices, copy);
                    continue;
                }
                int second = pose.mirrored() ? 2 : 1;
                int third = 3 - second;
                for (int j = 0; j < indices.limit(); j += 3) {
                    restVertex(target, indices.get(j), copy);
                    restVertex(target, indices.get(j + second), copy);
                    restVertex(target, indices.get(j + third), copy);
                    restVertex(target, indices.get(j + third), copy);
                }
            }
        }

        private void strokeTemplate(VertexOutput target, IntBuffer indices, int copy) {
            boolean point = mesh.primitive().topology() == Model.Topology.POINTS;
            int corner = copy * 4;
            for (int i = 0; i < indices.limit(); i += point ? 1 : 2) {
                int first = indices.get(i);
                int last = point ? first : indices.get(i + 1);
                int a = point ? first : i;
                int b = point ? first : i + 1;
                restVertex(target, first, a, corner);
                restVertex(target, last, b, corner + 1);
                restVertex(target, last, b, corner + 2);
                restVertex(target, first, a, corner + 3);
            }
        }

        private void restVertex(VertexOutput out, int vertex, int copy) {
            restVertex(out, vertex, vertex, copy);
        }

        private void restVertex(VertexOutput out, int vertex, int row, int copy) {
            int at = vertex * Geometry.STRIDE;
            int normal = at + Geometry.NORMAL;
            long rgba = rgba(at);
            int rg = (int) rgba;
            int ba = (int) (rgba >>> Integer.SIZE);
            int color = (ba & 0xff000000) | (rg & 0xff00) << 8 | (rg >>> 16 & 0xff00) | (ba >>> 8 & 0xff);
            out.addVertex(vertices.getFloat(at), vertices.getFloat(at + 4), vertices.getFloat(at + 8), color,
                    vertices.getFloat(at + Geometry.UV), vertices.getFloat(at + Geometry.UV + 4), row, copy,
                    vertices.getFloat(normal), vertices.getFloat(normal + 4), vertices.getFloat(normal + 8));
        }

        private void strokes(VertexOutput target, Matrix4f matrix, Matrix3f basis, Matrix4f grid, WorldLighting lighting,
                             Vector3f position, Vector3f normal) {
            boolean points = mesh.primitive().topology() == Model.Topology.POINTS;
            var ids = mesh.indices();
            for (int i = 0; i < ids.limit(); i += points ? 1 : 2) {
                int a = ids.get(i) * Geometry.STRIDE;
                int b = points ? a : ids.get(i + 1) * Geometry.STRIDE;
                float radius = renderer.strokeRadius;
                float x = 0;
                float y = radius;
                if (!points) {
                    Geometry.vector(vertices, b, position).sub(Geometry.vector(vertices, a, normal)).mulDirection(matrix);
                    float size = (float) Math.hypot(position.x, position.y);
                    if (size > 0) {
                        x = -radius * position.y / size;
                        y = radius * position.x / size;
                    }
                }
                float span = points ? radius : 0;
                vertex(target, a, matrix, basis, grid, lighting, position, normal, -span - x, -y);
                vertex(target, b, matrix, basis, grid, lighting, position, normal, span - x, -y);
                vertex(target, b, matrix, basis, grid, lighting, position, normal, span + x, y);
                vertex(target, a, matrix, basis, grid, lighting, position, normal, -span + x, y);
            }
        }

        private long rgba(int start) {
            return colors == null ? vertices.getLong(start + Geometry.COLOR)
                    : colors.getLong(start / Geometry.STRIDE * Long.BYTES);
        }

        private void vertex(VertexOutput out, int start, Matrix4f matrix, Matrix3f basis, Matrix4f grid, WorldLighting lighting,
                            Vector3f position, Vector3f normal, float dx, float dy) {
            Geometry.vector(vertices, start, position);
            int illumination = light;
            int color = paint.color(rgba(start));
            if (grid != null) {
                int cell = lighting.sampleGrid(grid.transformPosition(position, normal));
                illumination = WorldLighting.light(cell);
                color = lighting.shade(color, cell, normal);
            }
            position.mulPosition(matrix);
            Geometry.vector(vertices, start + Geometry.NORMAL, normal).mul(basis).normalize();
            if (!normal.isFinite()) {
                normal.set(0, 1, 0);
            }
            var coordinates = paint.extra == null ? vertices : paint.extra;
            int offset = paint.extra == null ? start + paint.uvOffset : start / Geometry.STRIDE * 2 * Float.BYTES;
            float s = paint.uvOffset < 0 ? 0 : coordinates.getFloat(offset) * paint.scaleU;
            float t = paint.uvOffset < 0 ? 0 : coordinates.getFloat(offset + Float.BYTES) * paint.scaleV;
            out.addVertex(position.x + dx, position.y + dy, position.z, color,
                    paint.u + paint.cos * s - paint.sin * t, paint.v + paint.sin * s + paint.cos * t, overlay, illumination,
                    normal.x, normal.y, normal.z);
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        RenderSystem.assertOnRenderThread();
        closed = true;
        current = null;
        regions.clear();
        retire(draws);
        world = null;
        if (geometry != null) geometry.close();
        if (meshShader != null) meshShader.close();
        deformation.close();
        textures.close();
    }
}
