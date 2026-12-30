package github.micheanl.mcgltf.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import github.micheanl.mcgltf.VertexStream;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BufferBuilder.class)
abstract class StagedMeshes implements VertexStream.Recorder {
    @Unique private VertexStream.Cache batch;
    @Unique private long revision;

    @Override
    public void capture(VertexStream.Cache source) {
        batch = source;
        revision = source.revision();
    }

    @Inject(method = "build", at = @At("RETURN"))
    private void finish(CallbackInfoReturnable<MeshData> result) {
        var mesh = result.getReturnValue();
        if (batch != null && mesh != null) {
            ((VertexStream.Recorded) (Object) mesh).bind(batch, revision);
        }
    }
}
