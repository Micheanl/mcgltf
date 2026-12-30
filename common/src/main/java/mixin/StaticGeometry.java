package github.micheanl.mcgltf.mixin;

import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import github.micheanl.mcgltf.MeshBuffer;
import github.micheanl.mcgltf.VertexStream;
import java.nio.ByteBuffer;
import java.util.Objects;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BufferUploader.class)
abstract class StaticGeometry {
    @Inject(method = "upload", at = @At("HEAD"), cancellable = true)
    private static void uploadMesh(MeshData data, CallbackInfoReturnable<VertexBuffer> result) {
        var batch = ((VertexStream.Recorded) (Object) data).batch();
        if (batch == null) {
            return;
        }
        var mesh = (MeshBuffer) batch.resident();
        // Legacy VertexBuffer owns the sorted indices as well as the vertex data.
        var order = data.indexBuffer();
        if (mesh == null || mesh.revision() != batch.revision() || !Objects.equals(order, mesh.indices())) {
            var indices = order == null ? null : ByteBuffer.allocate(order.remaining()).put(order.duplicate()).flip();
            mesh = new MeshBuffer(batch.revision(), indices);
            try {
                mesh.buffer().bind();
                mesh.buffer().upload(data);
                batch.replace(mesh);
            } catch (RuntimeException | Error e) {
                mesh.close();
                throw e;
            }
        } else {
            data.close();
            mesh.buffer().bind();
        }
        result.setReturnValue(mesh.buffer());
    }
}
