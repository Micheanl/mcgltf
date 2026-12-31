package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.Instancing;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(PreparedRenderType.class)
abstract class PreparedInstances implements Instancing {
    @Unique private int repetitions;

    @Override
    public void setInstanceCount(int count) {
        repetitions = count;
    }

    @ModifyArg(method = "drawFromBuffer(Lcom/mojang/blaze3d/buffers/GpuBuffer;Lcom/mojang/blaze3d/buffers/GpuBuffer;Lcom/mojang/blaze3d/IndexType;III)V", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/systems/RenderPass;drawIndexed(IIIII)V"), index = 1)
    private int geometryInstances(int original) {
        return repetitions > 1 ? repetitions : original;
    }
}
