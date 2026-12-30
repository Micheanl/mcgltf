package github.micheanl.mcgltf.mixin;

import com.mojang.blaze3d.vertex.VertexSorting;
import github.micheanl.mcgltf.MeshBuffer;
import net.minecraft.client.renderer.StagedVertexBuffer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(StagedVertexBuffer.Draw.class)
abstract class DrawBuffer implements MeshBuffer.Target {
    @Shadow @Final private VertexSorting quadSorting;
    @Unique private MeshBuffer mesh;

    @Override
    public void bind(MeshBuffer value) {
        mesh = value;
    }

    @Override
    public MeshBuffer mesh() {
        return mesh;
    }

    @Override
    public VertexSorting sorting() {
        return quadSorting;
    }
}
