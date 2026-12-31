package github.micheanl.mcgltf;

import com.mojang.blaze3d.vertex.VertexConsumer;

@FunctionalInterface
interface VertexOutput extends AutoCloseable {
    void addVertex(float x, float y, float z, int color, float u, float v,
                   int overlay, int light, float nx, float ny, float nz);

    default void finish() {}

    @Override
    default void close() {}

    static VertexOutput open(VertexConsumer target) {
        if (Integrations.bulkVertices() && (!(target instanceof VertexStream stream)
                || stream.entityStride() == VertexStream.STRIDE)) {
            return SodiumVertices.open(target);
        }
        return target::addVertex;
    }
}
