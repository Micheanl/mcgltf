package github.micheanl.mcgltf;

import com.mojang.blaze3d.buffers.BufferUsage;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import java.nio.ByteBuffer;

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
}
