package github.micheanl.mcgltf.mixin;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import github.micheanl.mcgltf.VertexStream;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(ByteBufferBuilder.class)
abstract class VertexStorage implements VertexStream.Storage {
    @Shadow private long pointer;
    @Shadow public abstract long reserve(int bytes);

    @Override
    public boolean containsVertices(long end, int bytes, int extra) {
        if (pointer == 0) {
            return false;
        }
        // Older builders store the write offset as a signed int.
        long cursor = reserve(0);
        long used = cursor - pointer;
        return (bytes == 0 || end == cursor) && used >= bytes && used <= Integer.MAX_VALUE - extra;
    }
}
