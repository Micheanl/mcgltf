package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import github.micheanl.mcgltf.compat.MaterialMipmaps;
import github.micheanl.mcgltf.compat.WorldEnvironment;
import github.micheanl.mcgltf.resources.Identifiers;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pbr.texture.PBRTextureManager;
import net.irisshaders.iris.pipeline.WorldRenderingPhase;
import net.irisshaders.iris.shadows.ShadowRenderer;
import net.irisshaders.iris.vertices.ImmediateState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OutlineBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.SimpleTexture;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GL45C;
import org.lwjgl.opengl.NVMeshShader;

final class MeshShader implements AutoCloseable {
    private static final int INSTANCE_BYTES = 144;
    private static final int TASK_BYTES = 8;
    private static final int CHANNELS = 5;
    private static final int MAX_OUTS = 5;
    private static final int TEXTURE_SLOTS = 13;
    private static final int ROLE_NONE = 0;
    private static final int ROLE_COLOR = 1;
    private static final int ROLE_BSL_MASK = 2;
    private static final int ROLE_BSL_NORMAL = 3;
    private static final int ROLE_COMP_MASK = 4;
    private static final int ROLE_COMP_REFLECTION = 5;
    private static final int ROLE_ZERO = 6;
    private static final Material.Channel[] MAPS = {
            Material.Channel.BASE_COLOR,
            Material.Channel.METALLIC_ROUGHNESS,
            Material.Channel.NORMAL,
            Material.Channel.OCCLUSION,
            Material.Channel.EMISSIVE
    };
    private static final int[] FILTER_KIND = {0, 4, 1, 4, 0};

    private static final class Program implements AutoCloseable {
        final int id;
        final boolean meshStage;
        final int emptyVao;
        final int projMat;
        final int frustumPlanes;
        final int cullMode;
        final int vertexOffset;
        final int baseColorFactor;
        final int emissiveFactor;
        final int mrnoFactor;
        final int alphaParams;
        final int uvOffsetScale;
        final int uvRotSet;
        final int sunDirVis;
        final int skyColor;
        final int viewToWorld;
        final int fogParams;
        final int fogColor;
        final int shadowMatrix;
        final int shadowParams;
        final int extCoat;
        final int extSheen;
        final int extAnisoIrid;
        final int extOptics;
        final int extScatter;
        final int pbrMode;
        final int packEncoding;
        final int envReady;
        final int sceneReady;
        final int outRoles;

        Program(String stageSource, String fragSource, boolean meshStage) {
            this.meshStage = meshStage;
            int stage = GL20C.glCreateShader(meshStage ? NVMeshShader.GL_MESH_SHADER_NV : GL20C.GL_VERTEX_SHADER);
            int frag = GL20C.glCreateShader(GL20C.GL_FRAGMENT_SHADER);
            int linked = GL20C.glCreateProgram();
            try {
                GL20C.glShaderSource(stage, stageSource);
                GL20C.glCompileShader(stage);
                if (GL20C.glGetShaderi(stage, GL20C.GL_COMPILE_STATUS) == 0) {
                    throw new IllegalStateException(GL20C.glGetShaderInfoLog(stage));
                }
                GL20C.glShaderSource(frag, fragSource);
                GL20C.glCompileShader(frag);
                if (GL20C.glGetShaderi(frag, GL20C.GL_COMPILE_STATUS) == 0) {
                    throw new IllegalStateException(GL20C.glGetShaderInfoLog(frag));
                }
                GL20C.glAttachShader(linked, stage);
                GL20C.glAttachShader(linked, frag);
                GL20C.glLinkProgram(linked);
                if (GL20C.glGetProgrami(linked, GL20C.GL_LINK_STATUS) == 0) {
                    throw new IllegalStateException(GL20C.glGetProgramInfoLog(linked));
                }
                id = linked;
                emptyVao = meshStage ? 0 : GL30C.glGenVertexArrays();
                projMat = GL20C.glGetUniformLocation(linked, "projMat");
                frustumPlanes = GL20C.glGetUniformLocation(linked, "frustumPlanes");
                cullMode = GL20C.glGetUniformLocation(linked, "cullMode");
                vertexOffset = GL20C.glGetUniformLocation(linked, "vertexOffset");
                baseColorFactor = GL20C.glGetUniformLocation(linked, "baseColorFactor");
                emissiveFactor = GL20C.glGetUniformLocation(linked, "emissiveFactor");
                mrnoFactor = GL20C.glGetUniformLocation(linked, "mrnoFactor");
                alphaParams = GL20C.glGetUniformLocation(linked, "alphaParams");
                uvOffsetScale = GL20C.glGetUniformLocation(linked, "uvOffsetScale");
                uvRotSet = GL20C.glGetUniformLocation(linked, "uvRotSet");
                sunDirVis = GL20C.glGetUniformLocation(linked, "sunDirVis");
                skyColor = GL20C.glGetUniformLocation(linked, "skyColor");
                viewToWorld = GL20C.glGetUniformLocation(linked, "viewToWorld");
                fogParams = GL20C.glGetUniformLocation(linked, "fogParams");
                fogColor = GL20C.glGetUniformLocation(linked, "fogColor");
                shadowMatrix = GL20C.glGetUniformLocation(linked, "shadowMatrix");
                shadowParams = GL20C.glGetUniformLocation(linked, "shadowParams");
                extCoat = GL20C.glGetUniformLocation(linked, "extCoat");
                extSheen = GL20C.glGetUniformLocation(linked, "extSheen");
                extAnisoIrid = GL20C.glGetUniformLocation(linked, "extAnisoIrid");
                extOptics = GL20C.glGetUniformLocation(linked, "extOptics");
                extScatter = GL20C.glGetUniformLocation(linked, "extScatter");
                pbrMode = GL20C.glGetUniformLocation(linked, "pbrMode");
                packEncoding = GL20C.glGetUniformLocation(linked, "packEncoding");
                envReady = GL20C.glGetUniformLocation(linked, "envReady");
                sceneReady = GL20C.glGetUniformLocation(linked, "sceneReady");
                outRoles = GL20C.glGetUniformLocation(linked, "outRoles");
            } catch (RuntimeException | Error failure) {
                GL20C.glDeleteProgram(linked);
                throw failure;
            } finally {
                GL20C.glDeleteShader(stage);
                GL20C.glDeleteShader(frag);
            }
        }

        @Override
        public void close() {
            if (emptyVao != 0) GL30C.glDeleteVertexArrays(emptyVao);
            GL20C.glDeleteProgram(id);
        }
    }

    private record ModelGroup(int[] ranges, int vertices, int descriptors, int vertexIndices, int triangleIndices) implements AutoCloseable {
        @Override
        public void close() {
            GL15C.glDeleteBuffers(vertices);
            GL15C.glDeleteBuffers(descriptors);
            GL15C.glDeleteBuffers(vertexIndices);
            GL15C.glDeleteBuffers(triangleIndices);
        }
    }

    private static Program shared;
    private static boolean checked;
    private static boolean supported;
    private static boolean hasNvMesh;

    private final Map<Integer, ModelGroup> groups = new HashMap<>();
    private final Matrix4f transform = new Matrix4f();
    private final Matrix4f modelView = new Matrix4f();
    private final Matrix4f shadowMat = new Matrix4f();
    private final Matrix3f normalMat = new Matrix3f();
    private final Matrix3f viewToWorldMat = new Matrix3f();
    private final Matrix3f worldToViewMat = new Matrix3f();
    private final Matrix4f lightMatrix = new Matrix4f();
    private final Vector3f center = new Vector3f();
    private final Vector3f lightPoint = new Vector3f();
    private final Vector3f sunView = new Vector3f();
    private final float[] projArray = new float[16];
    private final float[] shadowArray = new float[16];
    private final float[] planes = new float[24];
    private final float[] rotArray = new float[9];
    private final float[] uvOffsetScaleData = new float[CHANNELS * 4];
    private final float[] uvRotSetData = new float[CHANNELS * 4];
    private final float[] fogParamsData = new float[4];
    private final float[] fogColorData = new float[4];
    private final int[] savedTextures = new int[TEXTURE_SLOTS];
    private final int[] savedSsbos = new int[6];
    private final int[] mapIds = new int[CHANNELS];
    private final int[] pbrTextures = new int[2];
    private final int[] outRolesData = new int[MAX_OUTS];

    private ByteBuffer instanceData = ByteBuffer.allocateDirect(INSTANCE_BYTES * 32).order(ByteOrder.nativeOrder());
    private ByteBuffer taskData = ByteBuffer.allocateDirect(TASK_BYTES * 2048).order(ByteOrder.nativeOrder());
    private ByteBuffer dynamicVertexData = ByteBuffer.allocateDirect(64 * 1024).order(ByteOrder.nativeOrder());
    private int instanceBuffer;
    private int instanceCapacity;
    private int taskBuffer;
    private int taskCapacity;
    private int dynamicVertexBuffer;
    private int dynamicVertexCapacity;

    private boolean batching;
    private ModelGroup activeGroup;
    private RenderType activeLayer;
    private Model activeModel;
    private Material activeSurface;
    private Textures activeTextures;
    private ShaderFormat activeFormat;
    private ModelRenderer.Pass activePass;
    private int activeColorSet;
    private int activeVertexOffset;
    private boolean activeDynamic;
    private int instanceCount;
    private int taskCount;

    static boolean available() {
        if (!checked) {
            var caps = GL.getCapabilities();
            hasNvMesh = caps.OpenGL45 && caps.GL_NV_mesh_shader;
            supported = caps.OpenGL45;
            checked = true;
        }
        return supported;
    }

    private static Program program() {
        if (shared == null) {
            RenderSystem.assertOnRenderThread();
            String frag = readShader("shaders/mesh/pbr.frag");
            String stage = readShader(hasNvMesh ? "shaders/mesh/pbr.mesh" : "shaders/mesh/pbr.vert");
            shared = new Program(stage, frag, hasNvMesh);
        }
        return shared;
    }

    private static String readShader(String path) {
        try (var stream = Minecraft.getInstance().getResourceManager().open(Identifiers.create(path))) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static int uploadSsbo(ByteBuffer data) {
        int id = GL45C.glCreateBuffers();
        GL45C.glNamedBufferStorage(id, data, 0);
        return id;
    }

    private ModelGroup meshlets(ModelInstance instance, int colors) {
        var existing = groups.get(colors);
        if (existing != null) return existing;
        var output = Directory.result();
        var handle = Bindings.buildMeshlets(instance.gpuHandle(), colors, output);
        if (handle == null) return null;
        try {
            var directory = new Directory(output);
            int primitiveCount = directory.number();
            var rangeBytes = directory.buffer();
            var ranges = new int[primitiveCount * 3];
            rangeBytes.asIntBuffer().get(ranges);
            var vertices = directory.buffer();
            var descriptors = directory.buffer();
            var vertexIndices = directory.buffer();
            var triangleIndices = directory.buffer();
            directory.finish();
            int vbo = uploadSsbo(vertices);
            int mbo = uploadSsbo(descriptors);
            int ibo = uploadSsbo(vertexIndices);
            int tbo = uploadSsbo(triangleIndices);
            var group = new ModelGroup(ranges, vbo, mbo, ibo, tbo);
            groups.put(colors, group);
            return group;
        } finally {
            Bindings.releaseMeshlets(handle);
        }
    }

    private static void extractPlanes(Matrix4f p, float[] out) {
        setPlane(out, 0, p.m03() + p.m00(), p.m13() + p.m10(), p.m23() + p.m20(), p.m33() + p.m30());
        setPlane(out, 4, p.m03() - p.m00(), p.m13() - p.m10(), p.m23() - p.m20(), p.m33() - p.m30());
        setPlane(out, 8, p.m03() + p.m01(), p.m13() + p.m11(), p.m23() + p.m21(), p.m33() + p.m31());
        setPlane(out, 12, p.m03() - p.m01(), p.m13() - p.m11(), p.m23() - p.m21(), p.m33() - p.m31());
        setPlane(out, 16, p.m03() + p.m02(), p.m13() + p.m12(), p.m23() + p.m22(), p.m33() + p.m32());
        setPlane(out, 20, p.m03() - p.m02(), p.m13() - p.m12(), p.m23() - p.m22(), p.m33() - p.m32());
    }

    private static void setPlane(float[] out, int offset, float a, float b, float c, float d) {
        float length = (float) Math.sqrt(a * a + b * b + c * c);
        float inv = length > 1e-6f ? 1f / length : 1f;
        out[offset] = a * inv;
        out[offset + 1] = b * inv;
        out[offset + 2] = c * inv;
        out[offset + 3] = d * inv;
    }

    private void ensureInstanceCapacity(int needed) {
        if (instanceData.capacity() < needed) {
            int grown = Math.max(needed, instanceData.capacity() * 2);
            var resized = ByteBuffer.allocateDirect(grown).order(ByteOrder.nativeOrder());
            instanceData.flip();
            resized.put(instanceData);
            instanceData = resized;
        }
    }

    private void ensureTaskCapacity(int needed) {
        if (taskData.capacity() < needed) {
            int grown = Math.max(needed, taskData.capacity() * 2);
            var resized = ByteBuffer.allocateDirect(grown).order(ByteOrder.nativeOrder());
            taskData.flip();
            resized.put(taskData);
            taskData = resized;
        }
    }

    private void uploadDynamicBuffers() {
        int instBytes = instanceData.limit();
        if (instanceBuffer == 0 || instanceCapacity < instBytes) {
            if (instanceBuffer != 0) GL15C.glDeleteBuffers(instanceBuffer);
            instanceBuffer = GL15C.glGenBuffers();
            instanceCapacity = Math.max(instBytes, INSTANCE_BYTES * 32);
            GL15C.glBindBuffer(GL45C.GL_SHADER_STORAGE_BUFFER, instanceBuffer);
            GL15C.glBufferData(GL45C.GL_SHADER_STORAGE_BUFFER, instanceCapacity, GL15C.GL_STREAM_DRAW);
        } else {
            GL15C.glBindBuffer(GL45C.GL_SHADER_STORAGE_BUFFER, instanceBuffer);
        }
        GL15C.glBufferSubData(GL45C.GL_SHADER_STORAGE_BUFFER, 0L, instanceData);

        int tBytes = taskData.limit();
        if (taskBuffer == 0 || taskCapacity < tBytes) {
            if (taskBuffer != 0) GL15C.glDeleteBuffers(taskBuffer);
            taskBuffer = GL15C.glGenBuffers();
            taskCapacity = Math.max(tBytes, TASK_BYTES * 2048);
            GL15C.glBindBuffer(GL45C.GL_SHADER_STORAGE_BUFFER, taskBuffer);
            GL15C.glBufferData(GL45C.GL_SHADER_STORAGE_BUFFER, taskCapacity, GL15C.GL_STREAM_DRAW);
        } else {
            GL15C.glBindBuffer(GL45C.GL_SHADER_STORAGE_BUFFER, taskBuffer);
        }
        GL15C.glBufferSubData(GL45C.GL_SHADER_STORAGE_BUFFER, 0L, taskData);
        GL15C.glBindBuffer(GL45C.GL_SHADER_STORAGE_BUFFER, 0);
    }

    private static void resolveOutRoles(PackScene.Encoding encoding, int[] outRoles) {
        for (int i = 0; i < MAX_OUTS; i++) {
            int buf = GL11C.glGetInteger(GL20C.GL_DRAW_BUFFER0 + i);
            if (buf < GL30C.GL_COLOR_ATTACHMENT0) {
                outRoles[i] = i == 0 ? ROLE_COLOR : ROLE_NONE;
                continue;
            }
            int colortex = buf - GL30C.GL_COLOR_ATTACHMENT0;
            if (colortex == 0) {
                outRoles[i] = ROLE_COLOR;
            } else if (encoding.bsl()) {
                outRoles[i] = switch (colortex) {
                    case 3 -> ROLE_BSL_MASK;
                    case 6 -> ROLE_BSL_NORMAL;
                    default -> ROLE_ZERO;
                };
            } else if (encoding.complementary()) {
                outRoles[i] = switch (colortex) {
                    case 6 -> ROLE_COMP_MASK;
                    case 4 -> ROLE_COMP_REFLECTION;
                    default -> ROLE_ZERO;
                };
            } else {
                outRoles[i] = ROLE_ZERO;
            }
        }
    }

    void beginBatch() {
        batching = true;
    }

    void endBatch() {
        batching = false;
        flushBatch();
    }

    boolean submit(RenderContext context, ModelRenderer.Draw draw, Textures textures) {
        var encoding = PackScene.encoding();
        if (encoding == null || !available() || !ShaderPacks.irisActive() || ShaderPacks.shadowPass()
                || !IrisHelper.inWorldPass()
                || context.buffers() instanceof OutlineBufferSource
                || draw.mesh().primitive().topology() != Model.Topology.TRIANGLES || draw.rows() != null
                || draw.pass() == ModelRenderer.Pass.EMISSION) {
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
        if (draw.mesh() != instance.model().geometry.get(primitive)) {
            flushBatch();
            return false;
        }
        var surface = instance.surface(batch.material());
        for (var channel : MAPS) {
            if (surface.textureIndex(channel) >= 0 && surface.coordinates(channel).uvSet() > 1) {
                flushBatch();
                return false;
            }
        }
        int colorSet = instance.colorSet();
        var group = meshlets(instance, colorSet);
        if (group == null || primitive * 3 + 2 >= group.ranges.length) {
            flushBatch();
            return false;
        }
        int firstMeshlet = group.ranges[primitive * 3];
        int meshletCount = group.ranges[primitive * 3 + 1];
        int vertexBase = group.ranges[primitive * 3 + 2];
        if (meshletCount <= 0) {
            return true;
        }
        boolean dynamic = draw.vertices() != draw.mesh().vertices();

        var pose = context.poses().last().pose();
        float poseDet = pose.determinant3x3();
        if (!Float.isFinite(poseDet) || poseDet == 0) {
            flushBatch();
            return false;
        }

        var layers = draw.texture().layers();
        var layer = switch (draw.pass()) {
            case OPAQUE -> layers.solid();
            case TWO_SIDED -> layers.doubleSided();
            case BLENDED -> layers.translucent();
            case UNLIT -> layers.emissive();
            case EMISSION -> layers.additive();
        };

        if (taskCount > 0 && (dynamic || activeDynamic || activeGroup != group || !layer.equals(activeLayer)
                || activeSurface.base() != surface.base() || activePass != draw.pass()
                || activeColorSet != colorSet)) {
            flushBatch();
        }
        if (dynamic) {
            packDynamicVertices(draw.vertices(), draw.colors(), draw.mesh().primitive().vertexCount());
        }

        boolean sampleWorld = draw.copies().lighting() != null && draw.pass() != ModelRenderer.Pass.UNLIT;
        if (sampleWorld) batch.center(center);

        int startInstances = instanceCount;
        int startTasks = taskCount;
        int startInstPos = instanceData.position();
        int startTaskPos = taskData.position();
        ensureInstanceCapacity((startInstances + copies) * INSTANCE_BYTES);
        ensureTaskCapacity((startTasks + copies * meshletCount) * TASK_BYTES);

        int overlayU = draw.overlay() & 0xffff;
        int overlayV = draw.overlay() >>> 16;
        var baseView = RenderSystem.getModelViewMatrix();
        for (int i = 0; i < copies; i++) {
            transform.set(transforms, i * 16);
            float orientation = poseDet * transform.determinant3x3();
            if (!Float.isFinite(orientation) || orientation == 0) {
                instanceCount = startInstances;
                taskCount = startTasks;
                instanceData.position(startInstPos);
                taskData.position(startTaskPos);
                flushBatch();
                return false;
            }
            int light = draw.light();
            if (sampleWorld) {
                int sampled = draw.copies().grid(i).compactLight(transform, center, lightMatrix, lightPoint);
                if (sampled < 0) {
                    instanceCount = startInstances;
                    taskCount = startTasks;
                    instanceData.position(startInstPos);
                    taskData.position(startTaskPos);
                    flushBatch();
                    return false;
                }
                light = sampled;
            }
            baseView.mul(pose, modelView).mul(transform);
            normalMat.set(modelView).invert().transpose();
            int pos = instanceData.position();
            modelView.get(pos, instanceData);
            instanceData.position(pos + 64);
            instanceData.putFloat(normalMat.m00).putFloat(normalMat.m01).putFloat(normalMat.m02).putFloat(orientation < 0 ? -1f : 1f);
            instanceData.putFloat(normalMat.m10).putFloat(normalMat.m11).putFloat(normalMat.m12).putFloat(0f);
            instanceData.putFloat(normalMat.m20).putFloat(normalMat.m21).putFloat(normalMat.m22).putFloat(0f);
            instanceData.putFloat(0f).putFloat(0f).putFloat(0f).putFloat(1f);
            instanceData.putFloat(light & 0xffff).putFloat(light >>> 16).putFloat(overlayU).putFloat(overlayV);
            int idx = instanceCount++;
            for (int m = 0; m < meshletCount; m++) {
                taskData.putInt(firstMeshlet + m).putInt(idx);
            }
            taskCount += meshletCount;
        }

        if (activeLayer == null) {
            activeGroup = group;
            activeLayer = layer;
            activeModel = instance.model();
            activeSurface = surface;
            activeTextures = textures;
            activeFormat = draw.renderer().format();
            activePass = draw.pass();
            activeColorSet = colorSet;
            activeDynamic = dynamic;
            activeVertexOffset = dynamic ? vertexBase : 0;
        }
        if (!batching || dynamic) flushBatch();
        return true;
    }

    private void packDynamicVertices(ByteBuffer source, ByteBuffer colors, int count) {
        int needed = count * 64;
        if (dynamicVertexData.capacity() < needed) {
            dynamicVertexData = ByteBuffer.allocateDirect(Math.max(needed, dynamicVertexData.capacity() * 2))
                    .order(ByteOrder.nativeOrder());
        }
        dynamicVertexData.clear();
        for (int i = 0; i < count; i++) {
            int at = i * Geometry.STRIDE;
            long rgba = colors == null ? source.getLong(at + Geometry.COLOR) : colors.getLong(i * Long.BYTES);
            int r = Math.min(255, (((int) rgba & 0xffff) * 255 + 32767) / 65535);
            int g = Math.min(255, ((((int) (rgba >>> 16)) & 0xffff) * 255 + 32767) / 65535);
            int b = Math.min(255, ((((int) (rgba >>> 32)) & 0xffff) * 255 + 32767) / 65535);
            int a = Math.min(255, ((((int) (rgba >>> 48)) & 0xffff) * 255 + 32767) / 65535);
            int packed = r | (g << 8) | (b << 16) | (a << 24);
            dynamicVertexData.putFloat(source.getFloat(at));
            dynamicVertexData.putFloat(source.getFloat(at + 4));
            dynamicVertexData.putFloat(source.getFloat(at + 8));
            dynamicVertexData.putFloat(source.getFloat(at + Geometry.UV));
            dynamicVertexData.putFloat(source.getFloat(at + Geometry.NORMAL));
            dynamicVertexData.putFloat(source.getFloat(at + Geometry.NORMAL + 4));
            dynamicVertexData.putFloat(source.getFloat(at + Geometry.NORMAL + 8));
            dynamicVertexData.putFloat(source.getFloat(at + Geometry.UV + 4));
            dynamicVertexData.putFloat(source.getFloat(at + Geometry.TANGENT));
            dynamicVertexData.putFloat(source.getFloat(at + Geometry.TANGENT + 4));
            dynamicVertexData.putFloat(source.getFloat(at + Geometry.TANGENT + 8));
            dynamicVertexData.putFloat(source.getFloat(at + Geometry.TANGENT + 12));
            dynamicVertexData.putFloat(source.getFloat(at + Geometry.SECONDARY_UV));
            dynamicVertexData.putFloat(source.getFloat(at + Geometry.SECONDARY_UV + 4));
            dynamicVertexData.putFloat(Float.intBitsToFloat(packed));
            dynamicVertexData.putFloat(0f);
        }
        dynamicVertexData.flip();
    }

    private void uploadDynamicVertices() {
        int bytes = dynamicVertexData.limit();
        if (dynamicVertexBuffer == 0 || dynamicVertexCapacity < bytes) {
            if (dynamicVertexBuffer != 0) GL15C.glDeleteBuffers(dynamicVertexBuffer);
            dynamicVertexBuffer = GL15C.glGenBuffers();
            dynamicVertexCapacity = Math.max(bytes, 64 * 1024);
            GL15C.glBindBuffer(GL45C.GL_SHADER_STORAGE_BUFFER, dynamicVertexBuffer);
            GL15C.glBufferData(GL45C.GL_SHADER_STORAGE_BUFFER, dynamicVertexCapacity, GL15C.GL_STREAM_DRAW);
        } else {
            GL15C.glBindBuffer(GL45C.GL_SHADER_STORAGE_BUFFER, dynamicVertexBuffer);
        }
        GL15C.glBufferSubData(GL45C.GL_SHADER_STORAGE_BUFFER, 0L, dynamicVertexData);
        GL15C.glBindBuffer(GL45C.GL_SHADER_STORAGE_BUFFER, 0);
    }

    void flushBatch() {
        if (taskCount == 0 || activeLayer == null) {
            resetBatch();
            return;
        }
        var encoding = PackScene.encoding();
        if (encoding == null) {
            resetBatch();
            return;
        }
        instanceData.flip();
        taskData.flip();
        var layer = activeLayer;
        var group = activeGroup;
        var model = activeModel;
        var surface = activeSurface;
        var textures = activeTextures;
        var format = activeFormat;
        var pass = activePass;
        boolean dynamic = activeDynamic;
        int vertexOffset = activeVertexOffset;
        int totalTasks = taskCount;
        resetBatch();

        var client = Minecraft.getInstance();
        var manager = client.getTextureManager();
        var sky = SkyLight.current();
        MeshFog.read(fogParamsData, fogColorData);
        boolean hasSky = client.level != null && client.level.dimensionType().hasSkyLight();
        float sunVis = Math.clamp(sky.y() / 0.15f, 0f, 1f) * sky.visibility();
        WorldEnvironment.update(TextureResources.frame(), sky.x(), sky.y(), sky.z(), sunVis,
                sky.red(), sky.green(), sky.blue(), fogColorData[0], fogColorData[1], fogColorData[2], hasSky);

        layer.setupRenderState();
        var shader = RenderSystem.getShader();
        if (shader == null) {
            layer.clearRenderState();
            return;
        }
        int colorId = RenderSystem.getShaderTexture(0);
        MaterialMipmaps.bind(colorId, format);
        shader.setDefaultUniforms(VertexFormat.Mode.TRIANGLES, RenderSystem.getModelViewMatrix(),
                RenderSystem.getProjectionMatrix(), client.getWindow());
        shader.apply();

        int previousProgram = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM);
        int previousActive = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
        int previousVao = GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING);
        int previousShadowSampler = GL30C.glGetIntegeri(GL33C.GL_SAMPLER_BINDING, 8);
        for (int i = 0; i < savedTextures.length; i++) {
            GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + i);
            savedTextures[i] = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
        }
        for (int i = 0; i < savedSsbos.length; i++) {
            savedSsbos[i] = GL30C.glGetIntegeri(GL45C.GL_SHADER_STORAGE_BUFFER_BINDING, i);
        }
        try {
            resolveOutRoles(encoding, outRolesData);
            pbrTextures[0] = 0;
            pbrTextures[1] = 0;
            if (ShaderPacks.irisActive()) {
                IrisHelper.pbrTextures(colorId, pbrTextures);
            }
            int mode = 0;
            int mapMask = 0;
            if (colorId > 0 && (pbrTextures[0] > 0 || pbrTextures[1] > 0)) {
                mode = format == ShaderFormat.LAB_PBR ? 1 : 2;
                mapIds[0] = colorId;
                mapMask |= 1;
                if (pbrTextures[1] > 0) {
                    mapIds[1] = pbrTextures[1];
                    mapMask |= 2;
                } else {
                    mapIds[1] = 0;
                }
                if (pbrTextures[0] > 0) {
                    mapIds[2] = pbrTextures[0];
                    mapMask |= 4;
                } else {
                    mapIds[2] = 0;
                }
                mapIds[3] = 0;
                mapIds[4] = 0;
                var map = surface.coordinates(Material.Channel.BASE_COLOR);
                uvOffsetScaleData[0] = map.offsetU();
                uvOffsetScaleData[1] = map.offsetV();
                uvOffsetScaleData[2] = map.scaleU();
                uvOffsetScaleData[3] = map.scaleV();
                uvRotSetData[0] = (float) Math.sin(map.rotation());
                uvRotSetData[1] = (float) Math.cos(map.rotation());
                uvRotSetData[2] = map.uvSet();
                uvRotSetData[3] = 0f;
            } else {
                for (int i = 0; i < CHANNELS; i++) {
                    var channel = MAPS[i];
                    int idx = surface.textureIndex(channel);
                    if (idx >= 0) {
                        mapMask |= 1 << i;
                        var tex = textures.vanilla(model, surface, channel, true);
                        tex.retain();
                        int glId = PosePipeline.texture(manager.getTexture(Identifiers.create(tex.path)));
                        MaterialMipmaps.prepare(glId, FILTER_KIND[i]);
                        var gltfTex = model.textures().get(idx);
                        GL45C.glTextureParameteri(glId, GL11C.GL_TEXTURE_WRAP_S, gltfTex.wrapS());
                        GL45C.glTextureParameteri(glId, GL11C.GL_TEXTURE_WRAP_T, gltfTex.wrapT());
                        mapIds[i] = glId;
                        var map = surface.coordinates(channel);
                        int off = i * 4;
                        uvOffsetScaleData[off] = map.offsetU();
                        uvOffsetScaleData[off + 1] = map.offsetV();
                        uvOffsetScaleData[off + 2] = map.scaleU();
                        uvOffsetScaleData[off + 3] = map.scaleV();
                        uvRotSetData[off] = (float) Math.sin(map.rotation());
                        uvRotSetData[off + 1] = (float) Math.cos(map.rotation());
                        uvRotSetData[off + 2] = map.uvSet();
                        uvRotSetData[off + 3] = 0f;
                    } else {
                        mapIds[i] = 0;
                    }
                }
            }
            int lutId = PosePipeline.texture(manager.getTexture(Identifiers.create("textures/lighting/ggx.png")));
            GL45C.glTextureParameteri(lutId, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR);
            GL45C.glTextureParameteri(lutId, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
            GL45C.glTextureParameteri(lutId, GL11C.GL_TEXTURE_WRAP_S, GL45C.GL_CLAMP_TO_EDGE);
            GL45C.glTextureParameteri(lutId, GL11C.GL_TEXTURE_WRAP_T, GL45C.GL_CLAMP_TO_EDGE);

            int lightMapId = RenderSystem.getShaderTexture(2);
            int overlayMapId = RenderSystem.getShaderTexture(1);
            int shadowTex = PackScene.shadowTexture();
            int radTex = WorldEnvironment.radianceTexture();
            int irrTex = WorldEnvironment.irradianceTexture();
            int sceneColorTex = pass == ModelRenderer.Pass.BLENDED && PackScene.sceneColorTexture() > 0
                    ? PackScene.sceneColorTexture() : WorldEnvironment.worldColorTexture();
            int sceneDepthTex = pass == ModelRenderer.Pass.BLENDED && PackScene.sceneDepthTexture() > 0
                    ? PackScene.sceneDepthTexture() : WorldEnvironment.worldDepthTexture();

            var prog = program();
            GL20C.glUseProgram(prog.id);

            uploadDynamicBuffers();
            if (dynamic) {
                uploadDynamicVertices();
                GL30C.glBindBufferBase(GL45C.GL_SHADER_STORAGE_BUFFER, 0, dynamicVertexBuffer);
            } else {
                GL30C.glBindBufferBase(GL45C.GL_SHADER_STORAGE_BUFFER, 0, group.vertices);
            }
            GL30C.glBindBufferBase(GL45C.GL_SHADER_STORAGE_BUFFER, 1, group.descriptors);
            GL30C.glBindBufferBase(GL45C.GL_SHADER_STORAGE_BUFFER, 2, group.vertexIndices);
            GL30C.glBindBufferBase(GL45C.GL_SHADER_STORAGE_BUFFER, 3, group.triangleIndices);
            GL30C.glBindBufferBase(GL45C.GL_SHADER_STORAGE_BUFFER, 4, instanceBuffer);
            GL30C.glBindBufferBase(GL45C.GL_SHADER_STORAGE_BUFFER, 5, taskBuffer);

            for (int i = 0; i < CHANNELS; i++) {
                GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + i);
                GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, mapIds[i]);
            }
            GL13C.glActiveTexture(GL13C.GL_TEXTURE5);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, lutId);
            GL13C.glActiveTexture(GL13C.GL_TEXTURE6);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, lightMapId);
            GL13C.glActiveTexture(GL13C.GL_TEXTURE7);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, overlayMapId);
            GL13C.glActiveTexture(GL13C.GL_TEXTURE8);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, shadowTex);
            if (shadowTex > 0) {
                GL33C.glBindSampler(8, WorldEnvironment.shadowSampler());
            }
            GL13C.glActiveTexture(GL13C.GL_TEXTURE9);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, radTex);
            GL13C.glActiveTexture(GL13C.GL_TEXTURE10);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, irrTex);
            GL13C.glActiveTexture(GL13C.GL_TEXTURE11);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, sceneColorTex);
            GL13C.glActiveTexture(GL13C.GL_TEXTURE12);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, sceneDepthTex);

            var proj = RenderSystem.getProjectionMatrix();
            proj.get(projArray);
            extractPlanes(proj, planes);
            GL20C.glUniformMatrix4fv(prog.projMat, false, projArray);
            GL20C.glUniform4fv(prog.frustumPlanes, planes);
            GL20C.glUniform1i(prog.cullMode, surface.isDoubleSided() ? 1 : 0);
            GL20C.glUniform1i(prog.vertexOffset, vertexOffset);

            var baseColor = surface.baseColor();
            var emissive = surface.emissive().mul(surface.emissiveStrength());
            GL20C.glUniform4f(prog.baseColorFactor, baseColor.x, baseColor.y, baseColor.z, baseColor.w);
            GL20C.glUniform4f(prog.emissiveFactor, emissive.x, emissive.y, emissive.z, 0f);
            GL20C.glUniform4f(prog.mrnoFactor, surface.metallic(), surface.roughness(),
                    surface.normalScale(), surface.occlusionStrength());
            GL20C.glUniform4f(prog.alphaParams, surface.alphaCutoff(), surface.alphaMode().ordinal(),
                    pass == ModelRenderer.Pass.UNLIT || surface.isUnlit() ? 1f : 0f, mapMask);
            GL20C.glUniform4fv(prog.uvOffsetScale, uvOffsetScaleData);
            GL20C.glUniform4fv(prog.uvRotSet, uvRotSetData);

            viewToWorldMat.rotation(Visibility.camera(client).rotation());
            viewToWorldMat.transpose(worldToViewMat);
            worldToViewMat.transform(sunView.set(sky.x(), sky.y(), sky.z()));
            GL20C.glUniform4f(prog.sunDirVis, sunView.x, sunView.y, sunView.z, sunVis);
            GL20C.glUniform4f(prog.skyColor, sky.red(), sky.green(), sky.blue(), 1f);
            viewToWorldMat.get(rotArray);
            GL20C.glUniformMatrix3fv(prog.viewToWorld, false, rotArray);

            boolean shadowOk = shadowTex > 0 && IrisHelper.shadowMatrix(shadowMat);
            if (shadowOk) {
                shadowMat.get(shadowArray);
                float dist = Math.max(32f, PackScene.shadowDistance());
                float bias = Math.clamp(1f - 25.6f / dist, 0f, 0.95f);
                float invRes = 1f / Math.max(512, PackScene.shadowResolution());
                GL20C.glUniformMatrix4fv(prog.shadowMatrix, false, shadowArray);
                GL20C.glUniform4f(prog.shadowParams, bias, invRes, 1f, 0f);
            } else {
                GL20C.glUniform4f(prog.shadowParams, 0.85f, 1f / 2048f, 0f, 0f);
            }

            var sheen = surface.sheenColor();
            var diffTrans = surface.diffuseTransmissionColor();
            GL20C.glUniform4f(prog.extCoat, surface.clearcoat(), surface.clearcoatRoughness(),
                    surface.clearcoatNormalScale(), 0f);
            GL20C.glUniform4f(prog.extSheen, sheen.x, sheen.y, sheen.z,
                    (sheen.x > 0f || sheen.y > 0f || sheen.z > 0f) ? Math.max(0.05f, surface.sheenRoughness()) : 0f);
            GL20C.glUniform4f(prog.extAnisoIrid, surface.anisotropyStrength(), surface.anisotropyRotation(),
                    surface.iridescence(), (surface.iridescenceThicknessMinimum() + surface.iridescenceThicknessMaximum()) * 0.5f);
            GL20C.glUniform4f(prog.extOptics, surface.transmission(), surface.indexOfRefraction(),
                    surface.retroreflection(), surface.thickness());
            GL20C.glUniform4f(prog.extScatter, diffTrans.x, diffTrans.y, diffTrans.z,
                    Math.max(surface.diffuseTransmission(), surface.scatterStrength()));

            GL20C.glUniform4fv(prog.fogParams, fogParamsData);
            GL20C.glUniform4fv(prog.fogColor, fogColorData);
            GL20C.glUniform1i(prog.pbrMode, mode);
            GL20C.glUniform1i(prog.packEncoding, encoding.ordinal());
            GL20C.glUniform1i(prog.envReady, radTex > 0 && irrTex > 0 ? 1 : 0);
            GL20C.glUniform1i(prog.sceneReady, sceneColorTex > 0 && sceneDepthTex > 0 ? 1 : 0);
            GL20C.glUniform1iv(prog.outRoles, outRolesData);

            if (prog.meshStage) {
                int maxTasks = Math.max(1, GL11C.glGetInteger(NVMeshShader.GL_MAX_DRAW_MESH_TASKS_COUNT_NV));
                for (int first = 0; first < totalTasks; first += maxTasks) {
                    int chunk = Math.min(totalTasks - first, maxTasks);
                    NVMeshShader.glDrawMeshTasksNV(first, chunk);
                }
            } else {
                GL30C.glBindVertexArray(prog.emptyVao);
                GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, totalTasks * 288);
            }
            Profiling.current().incrementCounter("mcgltf.meshlets", totalTasks);
        } finally {
            GL33C.glBindSampler(8, previousShadowSampler);
            if (shared != null && !shared.meshStage) GL30C.glBindVertexArray(previousVao);
            for (int i = 0; i < savedSsbos.length; i++) {
                GL30C.glBindBufferBase(GL45C.GL_SHADER_STORAGE_BUFFER, i, savedSsbos[i]);
            }
            for (int i = 0; i < savedTextures.length; i++) {
                GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + i);
                GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, savedTextures[i]);
            }
            GL13C.glActiveTexture(previousActive);
            GL20C.glUseProgram(previousProgram);
            shader.clear();
            layer.clearRenderState();
        }
    }

    private void resetBatch() {
        instanceData.clear();
        taskData.clear();
        instanceCount = 0;
        taskCount = 0;
        activeGroup = null;
        activeLayer = null;
        activeModel = null;
        activeSurface = null;
        activeTextures = null;
        activeFormat = null;
        activePass = null;
        activeDynamic = false;
        activeVertexOffset = 0;
    }

    static void releaseShared() {
        if (shared != null) {
            shared.close();
            shared = null;
        }
    }

    @Override
    public void close() {
        endBatch();
        for (var group : groups.values()) group.close();
        groups.clear();
        if (instanceBuffer != 0) {
            GL15C.glDeleteBuffers(instanceBuffer);
            instanceBuffer = 0;
            instanceCapacity = 0;
        }
        if (taskBuffer != 0) {
            GL15C.glDeleteBuffers(taskBuffer);
            taskBuffer = 0;
            taskCapacity = 0;
        }
        if (dynamicVertexBuffer != 0) {
            GL15C.glDeleteBuffers(dynamicVertexBuffer);
            dynamicVertexBuffer = 0;
            dynamicVertexCapacity = 0;
        }
    }

    private static final class IrisHelper {
        static boolean inWorldPass() {
            if (ImmediateState.skipExtension.get()) return false;
            var pipeline = Iris.getPipelineManager().getPipelineNullable();
            if (pipeline == null) return false;
            var phase = pipeline.getPhase();
            return phase == WorldRenderingPhase.ENTITIES
                    || phase == WorldRenderingPhase.BLOCK_ENTITIES
                    || phase == WorldRenderingPhase.HAND_SOLID
                    || phase == WorldRenderingPhase.HAND_TRANSLUCENT;
        }

        static boolean shadowMatrix(Matrix4f out) {
            var mv = ShadowRenderer.MODELVIEW;
            var pr = ShadowRenderer.PROJECTION;
            if (mv == null || pr == null) return false;
            pr.mul(mv, out);
            return out.isFinite();
        }

        static void pbrTextures(int colorId, int[] out) {
            var holder = PBRTextureManager.INSTANCE.getOrLoadHolder(colorId);
            if (holder == null) return;
            if (holder.normalTexture() instanceof SimpleTexture normal) out[0] = normal.getId();
            if (holder.specularTexture() instanceof SimpleTexture specular) out[1] = specular.getId();
        }
    }
}
