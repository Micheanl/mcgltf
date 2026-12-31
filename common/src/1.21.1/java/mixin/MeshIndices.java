package github.micheanl.mcgltf.mixin;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(MeshData.class)
public interface MeshIndices {
    @Accessor("indexBuffer")
    void setIndexBuffer(ByteBufferBuilder.Result indices);
}
