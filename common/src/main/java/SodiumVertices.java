package github.micheanl.mcgltf;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.caffeinemc.mods.sodium.api.util.ColorARGB;
import net.caffeinemc.mods.sodium.api.util.NormI8;
import net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter;
import net.caffeinemc.mods.sodium.api.vertex.format.common.EntityVertex;
import org.lwjgl.system.MemoryStack;

final class SodiumVertices implements VertexOutput {
    private static final int QUAD = 4 * EntityVertex.STRIDE;
    private final VertexBufferWriter writer;
    private final MemoryStack stack;
    private final long start;
    private final int capacity;
    private int count;

    static VertexOutput open(VertexConsumer target) {
        var writer = SodiumBackend.writer(target);
        if (writer != null) {
            var output = new SodiumVertices(writer);
            if (output.capacity > 0) return output;
            output.close();
        }
        return target::addVertex;
    }

    private SodiumVertices(VertexBufferWriter writer) {
        this.writer = writer;
        stack = MemoryStack.stackPush();
        try {
            // Nested consumers can need a writable copy and scratch space of their own.
            int quads = stack.getPointer() / (4 * QUAD);
            capacity = quads * 4;
            start = quads == 0 ? 0 : stack.nmalloc(Integer.BYTES, quads * QUAD);
        } catch (RuntimeException | Error e) {
            stack.close();
            throw e;
        }
    }

    @Override
    public void addVertex(float x, float y, float z, int color, float u, float v,
                          int overlay, int light, float nx, float ny, float nz) {
        EntityVertex.write(start + (long) count * EntityVertex.STRIDE, x, y, z, ColorARGB.toABGR(color),
                u, v, overlay, light, NormI8.pack(nx, ny, nz));
        if (++count == capacity) finish();
    }

    @Override
    public void finish() {
        if (count != 0) {
            try (var scratch = MemoryStack.stackPush()) {
                SodiumBackend.push(writer, scratch, start, count);
            }
            count = 0;
        }
    }

    @Override
    public void close() {
        stack.close();
    }
}
