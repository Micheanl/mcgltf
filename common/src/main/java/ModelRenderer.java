package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import github.micheanl.mcgltf.resources.Identifiers;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureManager;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

public final class ModelRenderer implements AutoCloseable {
    private static final AtomicLong NEXT_ID = new AtomicLong();
    private static final int FULL_BRIGHT = 0x00f000f0;
    private static final int[] SRGB = colors();

    private final Model model;
    private final TextureManager textures;
    private final String prefix = "model/" + NEXT_ID.getAndIncrement() + "/";
    private final RenderLayers[] layers;
    private volatile boolean closed;

    public ModelRenderer(Model model) {
        RenderSystem.assertOnRenderThread();
        this.model = model;
        textures = Minecraft.getInstance().getTextureManager();
        layers = new RenderLayers[model.images.size() + 1];
        synchronized (model) {
            model.requireOpen();
            try {
                for (int i = 0; i < model.images.size(); i++) {
                    var image = model.images.get(i);
                    upload(i, image.width(), image.height(), image.pixels());
                }
                upload(model.images.size(), 1, 1, ByteBuffer.allocateDirect(4).putInt(0, -1));
            } catch (RuntimeException | Error e) {
                close();
                throw e;
            }
        }
    }

    private void upload(int index, int width, int height, ByteBuffer pixels) {
        String path = prefix + index;
        var layer = RenderLayers.create(path);
        TextureUpload.register(textures, path, width, height, pixels);
        layers[index] = layer;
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
        return SRGB[Math.min(4096, Math.max(0, Math.round(factor * component * (4096f / 255))))];
    }

    public void render(ModelInstance instance, RenderContext context) {
        synchronized (instance) {
            instance.requireOpen();
            if (closed || instance.model() != model) {
                throw new IllegalStateException("Renderer must own the instance's model and be open");
            }
            for (var batch : instance.batches) {
                if (!instance.isVisible(batch.node())) {
                    continue;
                }
                var mesh = model.geometry.get(batch.primitive());
                var vertices = batch.isDynamic() ? batch.vertices() : mesh.vertices();
                var transforms = batch.transforms();
                if (context.deferred()) {
                    if (batch.isDynamic()) {
                        vertices = snapshot(vertices);
                    }
                    transforms = snapshot(transforms);
                }
                int base = batch.material() * Material.SIZE;
                var surface = instance.surfaces;
                boolean unlit = surface.getFloat(base + 60) != 0;
                submit(instance, context, mesh, vertices, transforms, base, 0, unlit);
                if (!unlit && (surface.getFloat(base + 16) > 0 || surface.getFloat(base + 20) > 0
                        || surface.getFloat(base + 24) > 0) && surface.getFloat(base + 28) > 0) {
                    submit(instance, context, mesh, vertices, transforms, base, 4, true);
                }
            }
        }
    }

    private static ByteBuffer snapshot(ByteBuffer source) {
        return ByteBuffer.allocate(source.remaining()).order(ByteOrder.LITTLE_ENDIAN).put(source.duplicate()).flip();
    }

    private void submit(ModelInstance instance, RenderContext context, Model.Mesh mesh,
                        ByteBuffer vertices, ByteBuffer transforms, int base, int channel, boolean emissive) {
        var surface = instance.surfaces;
        int map = base + Material.FACTORS * 4 + channel * Material.MAP_SIZE * 4;
        int index = (int) surface.getFloat(map + 24);
        int image = index < 0 ? model.images.size() : model.textures().get(index).image();
        int factor = channel == 0 ? base : base + 16;
        float strength = channel == 0 ? 1 : surface.getFloat(base + 28);
        int alphaMode = (int) surface.getFloat(base + 52);
        var draw = new Draw(this, instance, mesh, vertices, transforms,
                surface.getFloat(factor) * strength, surface.getFloat(factor + 4) * strength,
                surface.getFloat(factor + 8) * strength, alphaMode == 0 ? 1 : surface.getFloat(base + 12),
                surface.getFloat(map), surface.getFloat(map + 4),
                surface.getFloat(map + 8), surface.getFloat(map + 12),
                (float) Math.sin(surface.getFloat(map + 16)), (float) Math.cos(surface.getFloat(map + 16)),
                surface.getFloat(map + 20) == 0 ? Geometry.UV : Geometry.SECONDARY_UV, emissive ? FULL_BRIGHT : context.light(),
                context.overlay(), alphaMode == 2, surface.getFloat(base + 56) != 0, emissive);
        context.submit(layers[image], draw);
    }

    record Draw(ModelRenderer renderer, ModelInstance instance, Model.Mesh mesh,
                ByteBuffer vertices, ByteBuffer transforms, float red, float green, float blue, float alpha,
                float u, float v, float scaleU, float scaleV, float sin, float cos, int uvOffset,
                int light, int overlay, boolean blended, boolean doubleSided, boolean emissive) {
        void emit(PoseStack.Pose pose, VertexConsumer target) {
            synchronized (instance) {
                if (renderer.closed || instance.isClosed()) {
                    return;
                }
                var matrix = new Matrix4f();
                var basis = new Matrix3f();
                var position = new Vector3f();
                var normal = new Vector3f();
                var ids = mesh.indices();
                for (int offset = 0; offset < transforms.remaining(); offset += Geometry.MATRIX_SIZE) {
                    Geometry.matrix(transforms, offset, matrix);
                    boolean reverse = matrix.determinant3x3() < 0;
                    matrix.normal(basis);
                    basis.mulLocal(pose.normal());
                    matrix.mulLocal(pose.pose());
                    switch (mesh.primitive().topology()) {
                        case TRIANGLES -> {
                            for (int i = 0; i < ids.remaining(); i += 12) {
                                int a = ids.getInt(i) * Geometry.VERTEX_SIZE;
                                int b = ids.getInt(i + (reverse ? 8 : 4)) * Geometry.VERTEX_SIZE;
                                int c = ids.getInt(i + (reverse ? 4 : 8)) * Geometry.VERTEX_SIZE;
                                vertex(target, a, matrix, basis, position, normal, 0, 0);
                                vertex(target, b, matrix, basis, position, normal, 0, 0);
                                vertex(target, c, matrix, basis, position, normal, 0, 0);
                                vertex(target, c, matrix, basis, position, normal, 0, 0);
                            }
                        }
                        case LINES, POINTS -> strokes(target, matrix, basis, position, normal);
                    }
                }
            }
        }

        private void strokes(VertexConsumer target, Matrix4f matrix, Matrix3f basis, Vector3f position, Vector3f normal) {
            boolean points = mesh.primitive().topology() == Model.Topology.POINTS;
            var ids = mesh.indices();
            for (int i = 0; i < ids.remaining(); i += points ? 4 : 8) {
                int a = ids.getInt(i) * Geometry.VERTEX_SIZE;
                int b = points ? a : ids.getInt(i + 4) * Geometry.VERTEX_SIZE;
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
            int rgba = vertices.getInt(start + Geometry.COLOR);
            int tint = Math.clamp(Math.round(alpha * (rgba >>> 24)), 0, 255) << 24
                    | color(red, rgba & 255) << 16 | color(green, rgba >>> 8 & 255) << 8
                    | color(blue, rgba >>> 16 & 255);
            float s = vertices.getFloat(start + uvOffset) * scaleU;
            float t = vertices.getFloat(start + uvOffset + 4) * scaleV;
            out.addVertex(position.x + dx, position.y + dy, position.z, tint,
                    u + cos * s - sin * t, v + sin * s + cos * t, overlay, light,
                    normal.x, normal.y, normal.z);
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        RenderSystem.assertOnRenderThread();
        closed = true;
        for (int i = 0; i < layers.length; i++) {
            if (layers[i] != null) {
                textures.release(Identifiers.create(prefix + i));
            }
        }
    }
}
