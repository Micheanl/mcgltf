package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.Minecraft;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

public final class ModelRenderer implements AutoCloseable {
    enum Pass { OPAQUE, TWO_SIDED, BLENDED, UNLIT, EMISSION }

    private static final int CACHE_BYTES = 16 << 20;
    private static final AtomicLong NEXT_ID = new AtomicLong();
    private static final int FULL_BRIGHT = 0x00f000f0;
    private static final int[] SRGB = colors();

    private final Model model;
    private final Textures textures;
    private final ArrayList<Draw> draws = new ArrayList<>();
    private ModelInstance current;
    private long revision;
    private int budget;
    private int light;
    private int overlay;
    private boolean usingShaders;
    private volatile boolean closed;

    public ModelRenderer(Model model) {
        this(model, ShaderFormat.LAB_PBR);
    }

    public ModelRenderer(Model model, ShaderFormat format) {
        RenderSystem.assertOnRenderThread();
        this.model = model;
        String prefix = "model/" + NEXT_ID.getAndIncrement() + "/";
        textures = new Textures(Minecraft.getInstance().getTextureManager(), prefix, Objects.requireNonNull(format));
        synchronized (model) {
            model.requireOpen();
        }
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
        return SRGB[Math.min(4096, Math.max(0, Math.round(factor * component * (4096f / 65535))))];
    }

    private static int tint(float red, float green, float blue, float alpha, long rgba) {
        return Math.clamp(Math.round(alpha * ((rgba >>> 48) / 257f)), 0, 255) << 24
                | color(red, (int) rgba & 65535) << 16 | color(green, (int) (rgba >>> 16) & 65535) << 8
                | color(blue, (int) (rgba >>> 32) & 65535);
    }

    public synchronized void render(ModelInstance instance, RenderContext context) {
        synchronized (instance) {
            instance.requireOpen();
            if (closed || instance.model() != model) {
                throw new IllegalStateException("Renderer must own the instance's model and be open");
            }
            boolean active = ShaderPacks.active();
            if (current != instance || revision != instance.revision || active != usingShaders
                    || light != context.light() || overlay != context.overlay()) {
                discard();
                budget = CACHE_BYTES;
                if (usingShaders && !active) {
                    textures.clearShaders();
                }
                usingShaders = active;
                prepare(instance, context);
                current = instance;
                revision = instance.revision;
                light = context.light();
                overlay = context.overlay();
            }
            for (int i = 0; i < draws.size(); i++) {
                context.submit(draws.get(i));
            }
        }
    }

    private void discard() {
        current = null;
        for (int i = 0; i < draws.size(); i++) {
            var cache = draws.get(i).cache;
            if (cache != null) {
                cache.retire();
            }
        }
        draws.clear();
    }

    private void prepare(ModelInstance instance, RenderContext context) {
        for (int i = 0; i < instance.batches.size(); i++) {
            var batch = instance.batches.get(i);
            if (!instance.isVisible(batch.node())) {
                continue;
            }
            var mesh = model.geometry.get(batch.primitive());
            var vertices = batch.isDynamic() ? Geometry.words(batch.vertices()) : mesh.vertices();
            // SubmitNodeCollector can replay a draw after this instance has advanced.
            var transforms = new float[batch.count() * 16];
            batch.transforms().asFloatBuffer().get(transforms);
            int base = batch.material() * Material.SIZE;
            var surface = instance.surfaces;
            boolean unlit = surface.getFloat(base + 60) != 0;
            var packed = usingShaders && !unlit ? textures.shader(instance, i) : null;
            var pass = unlit ? Pass.UNLIT : basePass(surface, base);
            add(instance, context, mesh, vertices, transforms, base, pass, packed);
            if (!usingShaders && !unlit && (surface.getFloat(base + 16) > 0 || surface.getFloat(base + 20) > 0
                    || surface.getFloat(base + 24) > 0) && surface.getFloat(base + 28) > 0) {
                add(instance, context, mesh, vertices, transforms, base, Pass.EMISSION, null);
            }
        }
    }

    private static Pass basePass(ByteBuffer surface, int base) {
        if (surface.getFloat(base + 52) == 2 || surface.getFloat(base + 128) > 0) {
            return Pass.BLENDED;
        }
        return surface.getFloat(base + 56) != 0 ? Pass.TWO_SIDED : Pass.OPAQUE;
    }

    private void add(ModelInstance instance, RenderContext context, Model.Mesh mesh, int[] vertices,
                     float[] transforms, int base, Pass pass, Textures.Texture<?> packed) {
        boolean emission = pass == Pass.EMISSION;
        int channel = emission ? Material.Channel.EMISSIVE.ordinal() : Material.Channel.BASE_COLOR.ordinal();
        var surface = instance.surfaces;
        int map = base + Material.FACTORS * 4 + channel * Material.MAP_SIZE * 4;
        int index = (int) surface.getFloat(map + 24);
        int image = index < 0 ? model.images.size() : model.textures().get(index).image();
        int factor = emission ? base + 16 : base;
        float strength = emission ? surface.getFloat(base + 28) : 1;
        int alphaMode = (int) surface.getFloat(base + 52);
        float alpha = alphaMode == 2 ? surface.getFloat(base + 12) : 1;
        float transmission = surface.getFloat(base + 128);
        if (packed == null) {
            alpha *= 1 - 0.9f * Math.clamp(transmission, 0, 1);
        }
        long size = (long) transforms.length / 16 * (mesh.primitive().indexCount() / 3) * 4;
        long bytes = Math.max(VertexStream.MIN_ALLOCATION, size * VertexStream.MAX_STRIDE);
        VertexStream.Cache cache = null;
        if (mesh.primitive().topology() == Model.Topology.TRIANGLES && vertices == mesh.vertices()
                && instance.animation() == -1 && size > 0 && bytes <= budget) {
            budget -= (int) bytes;
            cache = new VertexStream.Cache((int) size);
        }
        var texture = packed == null
                ? textures.vanilla(model, image, emission ? 0 : alphaMode, surface, base)
                : packed;
        float red = surface.getFloat(factor) * strength;
        float green = surface.getFloat(factor + 4) * strength;
        float blue = surface.getFloat(factor + 8) * strength;
        var draw = new Draw(cache, texture, pass, this, instance, mesh, vertices, transforms,
                red, green, blue, alpha, alphaMode == 2, tint(red, green, blue, alpha, -1L),
                surface.getFloat(map), surface.getFloat(map + 4),
                surface.getFloat(map + 8), surface.getFloat(map + 12),
                (float) Math.sin(surface.getFloat(map + 16)), (float) Math.cos(surface.getFloat(map + 16)),
                surface.getFloat(map + 20) == 0 ? Geometry.UV : Geometry.SECONDARY_UV,
                emission || pass == Pass.UNLIT ? FULL_BRIGHT : context.light(), context.overlay());
        draws.add(draw);
    }

    record Draw(VertexStream.Cache cache, Textures.Texture<?> texture, Pass pass, ModelRenderer renderer,
                ModelInstance instance, Model.Mesh mesh, int[] vertices, float[] transforms,
                float red, float green, float blue, float alpha, boolean vertexAlpha, int baseColor,
                float u, float v, float scaleU, float scaleV, float sin, float cos, int uvOffset,
                int light, int overlay) {
        void emit(PoseStack.Pose pose, VertexConsumer target) {
            synchronized (instance) {
                if (renderer.closed || instance.isClosed()) {
                    return;
                }
                VertexStream stream = cache != null && target instanceof VertexStream writer ? writer : null;
                int start = stream == null ? -1 : stream.completedVertices();
                byte[] cached = start >= 0 ? cache.lookup(stream, pose) : null;
                if (start == 0 && stream instanceof VertexStream.Recorder builder) {
                    builder.capture(cache);
                }
                if (cached != null && stream.entityStride() == VertexStream.STRIDE) {
                    stream.appendQuads(cached);
                    return;
                }
                var matrix = new Matrix4f();
                var basis = new Matrix3f();
                var position = new Vector3f();
                var normal = new Vector3f();
                var ids = mesh.indices();
                boolean mirrored = pose.pose().determinant3x3() < 0;
                // Iris finishes a quad when the next vertex starts. Leave the last quad to it.
                int first = cached == null ? 0 : transforms.length - 16;
                for (int offset = first; offset < transforms.length; offset += 16) {
                    matrix.set(transforms, offset);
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
                            for (int i = cached == null ? 0 : ids.length - 3; i < ids.length; i += 3) {
                                int a = ids[i] * Geometry.WORDS;
                                int b = ids[i + (reverse ? 2 : 1)] * Geometry.WORDS;
                                int c = ids[i + (reverse ? 1 : 2)] * Geometry.WORDS;
                                vertex(target, a, matrix, basis, position, normal, 0, 0);
                                if (cached != null) {
                                    stream.appendQuads(cached);
                                }
                                vertex(target, b, matrix, basis, position, normal, 0, 0);
                                vertex(target, c, matrix, basis, position, normal, 0, 0);
                                vertex(target, c, matrix, basis, position, normal, 0, 0);
                            }
                        }
                        case LINES, POINTS -> strokes(target, matrix, basis, position, normal);
                    }
                }
                if (start >= 0 && cached == null) {
                    cache.record(stream, start);
                }
            }
        }

        private void strokes(VertexConsumer target, Matrix4f matrix, Matrix3f basis, Vector3f position, Vector3f normal) {
            boolean points = mesh.primitive().topology() == Model.Topology.POINTS;
            var ids = mesh.indices();
            for (int i = 0; i < ids.length; i += points ? 1 : 2) {
                int a = ids[i] * Geometry.WORDS;
                int b = points ? a : ids[i + 1] * Geometry.WORDS;
                float radius = 0.005f;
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
                vertex(target, a, matrix, basis, position, normal, -span - x, -y);
                vertex(target, b, matrix, basis, position, normal, span - x, -y);
                vertex(target, b, matrix, basis, position, normal, span + x, y);
                vertex(target, a, matrix, basis, position, normal, -span + x, y);
            }
        }

        private void vertex(VertexConsumer out, int start, Matrix4f matrix, Matrix3f basis,
                            Vector3f position, Vector3f normal, float dx, float dy) {
            Geometry.vector(vertices, start, position).mulPosition(matrix);
            Geometry.vector(vertices, start + Geometry.NORMAL, normal).mul(basis).normalize();
            if (!normal.isFinite()) {
                normal.set(0, 1, 0);
            }
            long rgba = Integer.toUnsignedLong(vertices[start + Geometry.COLOR])
                    | (long) vertices[start + Geometry.COLOR + 1] << 32;
            int color = rgba == -1L ? baseColor
                    : tint(red, green, blue, alpha, vertexAlpha ? rgba : rgba | 0xffff000000000000L);
            float s = Float.intBitsToFloat(vertices[start + uvOffset]) * scaleU;
            float t = Float.intBitsToFloat(vertices[start + uvOffset + 1]) * scaleV;
            out.addVertex(position.x + dx, position.y + dy, position.z, color,
                    u + cos * s - sin * t, v + sin * s + cos * t, overlay, light,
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
        discard();
        textures.close();
    }
}
