package github.micheanl.mcgltf.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import github.micheanl.mcgltf.ShaderPacks;
import github.micheanl.mcgltf.VertexStream;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BufferBuilder.class)
abstract class EntityVertices implements VertexStream {
    @Shadow @Final private ByteBufferBuilder buffer;
    @Shadow @Final private int vertexSize;
    @Shadow(aliases = "entityFormat") @Final private boolean fullFormat;
    @Shadow private int elementsToFill;
    @Shadow private int vertices;
    @Shadow private long vertexPointer;
    @Shadow private boolean building;
    @Unique private boolean entityQuads;
    @Unique private boolean extended;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void checkMode(ByteBufferBuilder storage, @Coerce Object mode, @Coerce Object format, CallbackInfo info) {
        extended = vertexSize > STRIDE && vertexSize <= MAX_STRIDE && ShaderPacks.isEntityFormat(format);
        entityQuads = mode instanceof Enum<?> topology && topology.name().equals("QUADS")
                && (extended || fullFormat && vertexSize == STRIDE);
    }

    @Override
    public int entityStride() {
        return vertexSize;
    }

    @Override
    public int completedVertices() {
        return vertices % 4 == 0 && canAppend(0) ? vertices : -1;
    }

    @Unique
    private boolean canAppend(int bytes) {
        return building && entityQuads && elementsToFill == 0 && vertices >= 0
                && vertices <= 0xffffff - bytes / vertexSize
                && ((Storage) buffer).containsVertices(vertexPointer + vertexSize, vertices * vertexSize, bytes);
    }

    @Override
    public void appendQuads(byte[] source) {
        int bytes = source.length;
        if (bytes == 0 || !canAppend(bytes) || bytes % (4 * vertexSize) != 0 || vertices % 4 != (extended ? 1 : 0)) {
            throw new IllegalArgumentException("Invalid entity vertex batch");
        }
        long start = buffer.reserve(bytes);
        vertexPointer = start + bytes - vertexSize;
        if (extended) {
            // The first vertex of the final quad has already closed the preceding Iris quad.
            start -= vertexSize;
            MemoryUtil.memCopy(start, vertexPointer, vertexSize);
        }
        MemoryUtil.memByteBuffer(start, bytes).put(source);
        vertices += bytes / vertexSize;
    }

    @Override
    public void copyQuads(int start, byte[] destination) {
        int bytes = destination.length;
        int end = completedVertices();
        int tail = extended ? 4 : 0;
        if (start < 0 || start % 4 != 0 || end - tail <= start || bytes != (end - tail - start) * vertexSize) {
            throw new IllegalArgumentException("Invalid entity vertex range");
        }
        MemoryUtil.memByteBuffer(vertexPointer + vertexSize - (long) tail * vertexSize - bytes, bytes).get(destination);
    }
}
