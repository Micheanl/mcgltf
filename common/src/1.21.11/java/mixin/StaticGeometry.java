package github.micheanl.mcgltf.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import github.micheanl.mcgltf.MeshBuffer;
import github.micheanl.mcgltf.VertexStream;
import java.nio.ByteBuffer;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(RenderType.class)
abstract class StaticGeometry {
    @WrapOperation(method = "draw", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/VertexFormat;uploadImmediateVertexBuffer(Ljava/nio/ByteBuffer;)Lcom/mojang/blaze3d/buffers/GpuBuffer;"))
    private GpuBuffer uploadMesh(VertexFormat format, ByteBuffer bytes, Operation<GpuBuffer> upload, MeshData data) {
        var batch = ((VertexStream.Recorded) (Object) data).batch();
        if (batch == null) {
            return upload.call(format, bytes);
        }
        var mesh = (MeshBuffer) batch.resident();
        if (mesh == null || mesh.revision() != batch.revision()) {
            mesh = new MeshBuffer(batch.revision(), bytes);
            batch.replace(mesh);
        }
        return mesh.buffer();
    }
}
