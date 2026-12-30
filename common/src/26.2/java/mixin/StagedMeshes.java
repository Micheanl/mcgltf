package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.MeshBuffer;
import net.minecraft.client.renderer.StagedVertexBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(StagedVertexBuffer.class)
abstract class StagedMeshes implements MeshBuffer.Staging {
    @Shadow private StagedVertexBuffer.Draw lastBuildingDraw;

    @Override
    public MeshBuffer.Target currentMesh() {
        return (MeshBuffer.Target) lastBuildingDraw;
    }

    @Inject(method = "getExecuteInfo", at = @At("HEAD"), cancellable = true)
    private void useMesh(StagedVertexBuffer.Draw draw, CallbackInfoReturnable<StagedVertexBuffer.ExecuteInfo> result) {
        var mesh = ((MeshBuffer.Target) draw).mesh();
        if (mesh != null) {
            result.setReturnValue(mesh.commands());
        }
    }
}
