package github.micheanl.mcgltf;

import com.mojang.blaze3d.buffers.BufferType;
import com.mojang.blaze3d.buffers.BufferUsage;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.ByteBuffer;

public record MeshBuffer(GpuBuffer buffer, long revision) implements VertexStream.Resident {
    public MeshBuffer(long revision, ByteBuffer data) {
        this(RenderSystem.getDevice().createBuffer(() -> "glTF mesh", BufferType.VERTICES,
                BufferUsage.STATIC_WRITE, data), revision);
    }

    @Override
    public void close() {
        buffer.close();
    }
}
