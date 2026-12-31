package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.Instancing;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(RenderType.class)
abstract class InstanceCount implements Instancing {
    @Unique private int repetitions;

    @Override
    public void setInstanceCount(int count) {
        repetitions = count;
    }

    @Inject(method = "prepare", at = @At("RETURN"))
    private void prepareInstances(CallbackInfoReturnable<PreparedRenderType> result) {
        if (repetitions > 1) {
            Instancing.configure(result.getReturnValue(), repetitions);
        }
    }
}
