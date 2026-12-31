package github.micheanl.mcgltf;

import com.mojang.blaze3d.buffers.BufferUsage;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import github.micheanl.mcgltf.compat.IrisInstances;
import github.micheanl.mcgltf.compat.MaterialMipmaps;
import github.micheanl.mcgltf.mixin.MeshIndices;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.LinkedHashMap;
import java.util.Objects;
import net.irisshaders.iris.vertices.ImmediateState;
import net.irisshaders.iris.vertices.IrisVertexFormats;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.CompiledShaderProgram;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.system.MemoryUtil;

public record MeshBuffer(VertexBuffer buffer, long revision, ByteBuffer indices) implements VertexStream.Resident {
    public MeshBuffer(long revision, ByteBuffer indices) {
        this(new VertexBuffer(BufferUsage.STATIC_WRITE), revision, indices);
    }

    public void upload(MeshData data) {
        bind();
        buffer.upload(data);
    }

    public void bind() {
        buffer.bind();
    }

    @Override
    public void close() {
        buffer.close();
    }

    public static RenderContext indexed(RenderContext source) {
        if (!ShaderPacks.irisActive() || source.buffers() instanceof RenderContext.IndexedSource) return source;
        return new RenderContext(source.poses(), new Source(source.buffers()), source.light(), source.overlay());
    }

    private record Source(MultiBufferSource target) implements RenderContext.IndexedSource {
        @Override public VertexConsumer getBuffer(RenderType type) { return target.getBuffer(type); }
        @Override public ModelRenderer.GeometryBuffer allocate() { return new Entities(); }
    }

    private record Key(int primitive, int colors, ModelRenderer.Paint paint, boolean reversed) {}
    private record Entry(VertexBuffer buffer, int bytes, int indexCount, int indexType) {}

    private static final class Entities implements ModelRenderer.GeometryBuffer {
        private static final VertexFormat FORMAT = IrisVertexFormats.ENTITY;
        private static final VertexFormatElement ENTITY_ELEMENT = element(IrisVertexFormats.ENTITY_ID_ATTRIBUTE);
        private static final VertexFormatElement MID_TEXTURE_ELEMENT = element(IrisVertexFormats.MID_TEXTURE_ATTRIBUTE);
        private static final VertexFormatElement TANGENT_ELEMENT = element(IrisVertexFormats.TANGENT_ATTRIBUTE);
        private static final int UV1_INDEX = FORMAT.getElements().indexOf(VertexFormatElement.UV1);
        private static final int UV2_INDEX = FORMAT.getElements().indexOf(VertexFormatElement.UV2);
        private static final int ENTITY_INDEX = ENTITY_ELEMENT == null ? -1 : FORMAT.getElements().indexOf(ENTITY_ELEMENT);
        private static final ByteBuffer LAYOUT = layout();
        private static final long LIMIT = ModelRenderer.CACHE_BYTES * 2L;
        private static final int STATE_BYTES = 16;

        private final LinkedHashMap<Key, Entry> entries = new LinkedHashMap<>(16, 0.75f, true);
        private final ByteBuffer stateData = ByteBuffer.allocateDirect(STATE_BYTES).order(ByteOrder.nativeOrder());
        private final Matrix4f transform = new Matrix4f();
        private final Matrix4f modelView = new Matrix4f();
        private final Matrix4f inverseModelView = new Matrix4f();
        private final Matrix3f normalMatrix = new Matrix3f();
        private final Matrix4f lightMatrix = new Matrix4f();
        private final Vector3f center = new Vector3f();
        private final Vector3f lightPoint = new Vector3f();
        private final float[] matrix4 = new float[16];
        private final float[] matrix3 = new float[9];
        private int[] copyLights = new int[1];
        private boolean[] copyReversed = new boolean[1];
        private Matrix4f[] copyMatrices = new Matrix4f[1];
        private boolean activeInstanced;
        private int stateBuffer;
        private int lastOverlay;
        private int lastLight;
        private long lastEntity;
        private boolean stateReady;
        private boolean batching;
        private RenderType activeLayer;
        private CompiledShaderProgram activeShader;
        private Uniform activeModelView;
        private Uniform activeModelViewInverse;
        private Uniform activeNormalMatrix;
        private VertexBuffer activeBuffer;
        private long bytes;

        private static VertexFormatElement element(String name) {
            int index = FORMAT.getElementAttributeNames().indexOf(name);
            var elements = FORMAT.getElements();
            return index >= 0 && index < elements.size() ? elements.get(index) : null;
        }

        private static ByteBuffer layout() {
            if (UV1_INDEX < 0 || UV2_INDEX < 0 || ENTITY_INDEX < 0 || ENTITY_ELEMENT == null
                    || MID_TEXTURE_ELEMENT == null || TANGENT_ELEMENT == null || ENTITY_ELEMENT.byteSize() > 8) return null;
            var attributes = new VertexFormatElement[]{
                    VertexFormatElement.POSITION, VertexFormatElement.COLOR, VertexFormatElement.UV0,
                    VertexFormatElement.UV1, VertexFormatElement.UV2, VertexFormatElement.NORMAL,
                    ENTITY_ELEMENT, MID_TEXTURE_ELEMENT, TANGENT_ELEMENT
            };
            var data = ByteBuffer.allocateDirect((1 + attributes.length) * Integer.BYTES).order(ByteOrder.nativeOrder());
            data.putInt(FORMAT.getVertexSize());
            for (var element : attributes) {
                if (!FORMAT.contains(element)) return null;
                data.putInt(FORMAT.getOffset(element));
            }
            return data.flip();
        }

        private int stateBuffer() {
            if (stateBuffer == 0) {
                stateBuffer = GL15C.glGenBuffers();
                GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, stateBuffer);
                GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, STATE_BYTES, GL15C.GL_STREAM_DRAW);
                GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, 0);
            }
            return stateBuffer;
        }

        private void updateState(int overlay, int light, long entity) {
            if (stateReady && overlay == lastOverlay && light == lastLight && entity == lastEntity) return;
            stateData.clear();
            stateData.putInt(overlay);
            stateData.putInt(light);
            stateData.putShort((short) entity);
            stateData.putShort((short) (entity >>> 16));
            stateData.putShort((short) (entity >>> 32));
            stateData.putShort((short) 0);
            stateData.flip();
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, stateBuffer());
            GL15C.glBufferSubData(GL15C.GL_ARRAY_BUFFER, 0L, stateData);
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, 0);
            lastOverlay = overlay;
            lastLight = light;
            lastEntity = entity;
            stateReady = true;
        }

        private void uploadMatrices() {
            if (activeModelView != null) {
                activeModelView.set(modelView);
                activeModelView.upload();
            }
            if (activeModelViewInverse != null) {
                modelView.invert(inverseModelView).get(matrix4);
                activeModelViewInverse.set(matrix4);
                activeModelViewInverse.upload();
            }
            if (activeNormalMatrix != null) {
                normalMatrix.set(modelView).invert().transpose().get(matrix3);
                activeNormalMatrix.set(matrix3);
                activeNormalMatrix.upload();
            }
        }

        private Entry acquire(ModelRenderer.Draw draw, Key key, Entry keep) {
            var entry = entries.get(key);
            if (entry != null) return entry;
            flushBatch();
            entry = upload(draw, key);
            if (entry == null) return null;
            var iterator = entries.entrySet().iterator();
            while (iterator.hasNext() && bytes + entry.bytes > LIMIT) {
                var candidate = iterator.next().getValue();
                if (candidate == keep) continue;
                iterator.remove();
                bytes -= candidate.bytes;
                candidate.buffer.close();
            }
            entries.put(key, entry);
            bytes += entry.bytes;
            Profiling.current().incrementCounter("mcgltf.indexedBytes", entry.bytes);
            return entry;
        }

        @Override
        public void beginBatch() {
            batching = true;
        }

        @Override
        public void flushBatch() {
            if (activeLayer == null) return;
            try {
                if (activeBuffer != null) {
                    VertexBuffer.unbind();
                    activeBuffer = null;
                }
                if (activeShader != null) {
                    activeShader.clear();
                    activeShader = null;
                }
            } finally {
                var layer = activeLayer;
                activeLayer = null;
                activeModelView = null;
                activeModelViewInverse = null;
                activeNormalMatrix = null;
                layer.clearRenderState();
            }
        }

        @Override
        public void endBatch() {
            batching = false;
            flushBatch();
        }

        @Override
        public boolean submit(RenderContext context, ModelRenderer.Draw draw) {
            if (LAYOUT == null || !GL.getCapabilities().OpenGL33 || draw.paint().extra() != null
                    || ImmediateState.skipExtension.get() || draw.mesh().indices().remaining() == 0) {
                flushBatch();
                return false;
            }
            int copies = draw.copies().count();
            var transforms = draw.transforms();
            if (copies <= 0 || transforms.length < copies * 16) {
                flushBatch();
                return false;
            }
            var instance = draw.instance();
            var batch = instance.batches.get(draw.batchIndex());
            int primitive = batch.primitive();
            var mesh = draw.mesh();
            if (mesh != instance.model().geometry.get(primitive)) {
                flushBatch();
                return false;
            }
            if (copyLights.length < copies) {
                copyLights = new int[copies];
                copyReversed = new boolean[copies];
            }
            var pose = context.poses().last().pose();
            float poseDet = pose.determinant3x3();
            if (!Float.isFinite(poseDet) || poseDet == 0) {
                flushBatch();
                return false;
            }
            boolean sampleWorld = draw.copies().lighting() != null
                    && draw.pass() != ModelRenderer.Pass.EMISSION && draw.pass() != ModelRenderer.Pass.UNLIT;
            if (sampleWorld) batch.center(center);
            boolean needNormal = false;
            boolean needReversed = false;
            for (int i = 0; i < copies; i++) {
                transform.set(transforms, i * 16);
                float orientation = poseDet * transform.determinant3x3();
                if (!Float.isFinite(orientation) || orientation == 0) {
                    flushBatch();
                    return false;
                }
                boolean reversed = orientation < 0;
                copyReversed[i] = reversed;
                if (reversed) needReversed = true;
                else needNormal = true;
                if (sampleWorld) {
                    int sampled = draw.copies().grid(i).compactLight(transform, center, lightMatrix, lightPoint);
                    if (sampled < 0) {
                        flushBatch();
                        return false;
                    }
                    copyLights[i] = sampled;
                } else {
                    copyLights[i] = draw.light();
                }
            }
            Entry normalEntry = null;
            Entry reversedEntry = null;
            if (needNormal) {
                normalEntry = acquire(draw, new Key(primitive, instance.colorSet(), draw.paint(), false), null);
                if (normalEntry == null) return false;
            }
            if (needReversed) {
                reversedEntry = acquire(draw, new Key(primitive, instance.colorSet(), draw.paint(), true), normalEntry);
                if (reversedEntry == null) return false;
            }
            var layers = draw.texture().layers();
            var layer = switch (draw.pass()) {
                case OPAQUE -> layers.solid();
                case TWO_SIDED -> layers.doubleSided();
                case BLENDED -> layers.translucent();
                case UNLIT -> layers.emissive();
                case EMISSION -> layers.additive();
            };
            long entity = ShaderPacks.entityState();
            int overlay = draw.overlay();
            boolean started = false;
            if (!layer.equals(activeLayer)) {
                flushBatch();
                layer.setupRenderState();
                var shader = RenderSystem.getShader();
                if (shader == null) {
                    layer.clearRenderState();
                    return false;
                }
                MaterialMipmaps.bind(RenderSystem.getShaderTexture(0), draw.renderer().format());
                transform.set(transforms, 0);
                RenderSystem.getModelViewMatrix().mul(pose, modelView).mul(transform);
                shader.setDefaultUniforms(VertexFormat.Mode.TRIANGLES, modelView, RenderSystem.getProjectionMatrix(),
                        Minecraft.getInstance().getWindow());
                shader.apply();
                activeLayer = layer;
                activeShader = shader;
                activeModelView = shader.MODEL_VIEW_MATRIX;
                activeModelViewInverse = shader.getUniform("ModelViewMatInverse");
                activeNormalMatrix = shader.getUniform("NormalMat");
                activeInstanced = GL20C.glGetUniformLocation(GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM), PackLighting.INSTANCE_SAMPLER) >= 0;
                activeBuffer = null;
                started = true;
            }
            try {
                boolean sameLight = true;
                for (int i = 1; i < copies; i++) {
                    if (copyLights[i] != copyLights[0]) {
                        sameLight = false;
                        break;
                    }
                }
                if (copies > 1 && activeInstanced && sameLight && !(needNormal && needReversed)) {
                    if (copyMatrices.length < copies) {
                        var grown = new Matrix4f[copies];
                        System.arraycopy(copyMatrices, 0, grown, 0, copyMatrices.length);
                        for (int i = copyMatrices.length; i < copies; i++) grown[i] = new Matrix4f();
                        copyMatrices = grown;
                    } else if (copyMatrices[0] == null) {
                        for (int i = 0; i < copyMatrices.length; i++) copyMatrices[i] = new Matrix4f();
                    }
                    var baseView = RenderSystem.getModelViewMatrix();
                    for (int i = 0; i < copies; i++) {
                        transform.set(transforms, i * 16);
                        baseView.mul(pose, copyMatrices[i]).mul(transform);
                    }
                    if (IrisInstances.upload(copyMatrices, copies)) {
                        var entry = needReversed ? reversedEntry : normalEntry;
                        if (entry.buffer != activeBuffer) {
                            entry.buffer.bind();
                            activeBuffer = entry.buffer;
                        }
                        updateState(overlay, copyLights[0], entity);
                        if (!started) {
                            modelView.set(copyMatrices[0]);
                            uploadMatrices();
                        }
                        GL31C.glDrawElementsInstanced(GL11C.GL_TRIANGLES, entry.indexCount, entry.indexType, 0L, copies);
                        Profiling.current().incrementCounter("mcgltf.indexedMeshes", copies);
                        if (!batching) flushBatch();
                        return true;
                    }
                }
                for (int i = 0; i < copies; i++) {
                    var entry = copyReversed[i] ? reversedEntry : normalEntry;
                    if (entry.buffer != activeBuffer) {
                        entry.buffer.bind();
                        activeBuffer = entry.buffer;
                    }
                    updateState(overlay, copyLights[i], entity);
                    if (!started || i > 0) {
                        transform.set(transforms, i * 16);
                        RenderSystem.getModelViewMatrix().mul(pose, modelView).mul(transform);
                        uploadMatrices();
                    }
                    entry.buffer.draw();
                }
                Profiling.current().incrementCounter("mcgltf.indexedMeshes", copies);
                if (!batching) flushBatch();
                return true;
            } catch (RuntimeException | Error failure) {
                flushBatch();
                throw failure;
            }
        }

        private Entry upload(ModelRenderer.Draw draw, Key key) {
            var mesh = draw.mesh();
            var indices = mesh.indices();
            int count = mesh.primitive().vertexCount();
            int indexCount = indices.remaining();
            var width = VertexFormat.IndexType.least(count);
            long vertexBytes = (long) count * FORMAT.getVertexSize();
            long indexBytes = (long) indexCount * width.bytes;
            if (vertexBytes + indexBytes > LIMIT || count == 0) return null;
            int size = (int) (vertexBytes + indexBytes);
            try (var staging = new ByteBufferBuilder((int) vertexBytes);
                 var index = new ByteBufferBuilder((int) indexBytes)) {
                long address = staging.reserve((int) vertexBytes);
                var vertices = MemoryUtil.memByteBuffer(address, (int) vertexBytes);
                if (Bindings.writeEntity(draw.instance().gpuHandle(), draw.batchIndex(), key.colors, 0L,
                        0, 0, LAYOUT, LAYOUT.remaining(), vertices, vertices.capacity()) != 0) return null;
                var elements = MemoryUtil.memByteBuffer(index.reserve((int) indexBytes), (int) indexBytes)
                        .order(ByteOrder.nativeOrder());
                int base = indices.position();
                for (int i = 0; i < indexCount; i++) {
                    int row = key.reversed ? i / 3 * 3 + (3 - i % 3) % 3 : i;
                    int value = indices.get(base + row);
                    if (width == VertexFormat.IndexType.SHORT) elements.putShort((short) value);
                    else elements.putInt(value);
                }
                var state = new MeshData.DrawState(FORMAT, count, indexCount, VertexFormat.Mode.TRIANGLES, width);
                var result = new MeshData(Objects.requireNonNull(staging.build()), state);
                ((MeshIndices) result).setIndexBuffer(Objects.requireNonNull(index.build()));
                var gpu = new VertexBuffer(BufferUsage.STATIC_WRITE);
                try {
                    gpu.bind();
                    gpu.upload(result);
                    GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, stateBuffer());
                    VertexFormatElement.UV1.setupBufferState(UV1_INDEX, 0L, STATE_BYTES);
                    GL33C.glVertexAttribDivisor(UV1_INDEX, Integer.MAX_VALUE);
                    VertexFormatElement.UV2.setupBufferState(UV2_INDEX, 4L, STATE_BYTES);
                    GL33C.glVertexAttribDivisor(UV2_INDEX, Integer.MAX_VALUE);
                    ENTITY_ELEMENT.setupBufferState(ENTITY_INDEX, 8L, STATE_BYTES);
                    GL33C.glVertexAttribDivisor(ENTITY_INDEX, Integer.MAX_VALUE);
                    GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, 0);
                    return new Entry(gpu, size, indexCount, width.asGLType);
                } catch (RuntimeException | Error failure) {
                    gpu.close();
                    throw failure;
                } finally {
                    VertexBuffer.unbind();
                }
            }
        }

        @Override
        public void close() {
            endBatch();
            for (var entry : entries.values()) entry.buffer.close();
            entries.clear();
            bytes = 0;
            if (stateBuffer != 0) {
                GL15C.glDeleteBuffers(stateBuffer);
                stateBuffer = 0;
            }
            stateReady = false;
        }
    }
}
