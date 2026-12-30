package github.micheanl.mcgltf.mixin;

import com.mojang.blaze3d.vertex.MeshData;
import github.micheanl.mcgltf.VertexStream;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(MeshData.class)
abstract class DrawBuffer implements VertexStream.Recorded {
    @Shadow public abstract MeshData.DrawState drawState();
    @Unique private VertexStream.Cache batch;
    @Unique private long revision;

    @Override
    public void bind(VertexStream.Cache source, long version) {
        batch = source;
        revision = version;
    }

    @Override
    public VertexStream.Cache batch() {
        if (batch == null) {
            return null;
        }
        int vertices = drawState().vertexCount();
        return batch.accepts(revision, vertices) ? batch : null;
    }
}
