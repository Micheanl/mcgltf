package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.Instancing;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(RenderType.class)
abstract class InstanceCount implements Instancing {
    @Unique private int repetitions;

    @Override
    public void setInstanceCount(int count) {
        repetitions = count;
    }

    @ModifyArg(method = "draw", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/systems/RenderPass;drawIndexed(IIII)V"), index = 3)
    private int geometryInstances(int original) {
        return repetitions > 1 ? repetitions : original;
    }
}
