package github.micheanl.mcgltf.neoforge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import github.micheanl.mcgltf.Appearances;
import github.micheanl.mcgltf.RenderContext;
import github.micheanl.mcgltf.neoforge.compat.Kinetics;
import net.minecraft.client.renderer.MultiBufferSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Desc;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.simibubi.create.content.kinetics.base.KineticBlockEntityRenderer", remap = false)
abstract class KineticBlocks {
    @Inject(target = @Desc(value = "renderSafe", args = {KineticBlockEntity.class, float.class,
            PoseStack.class, MultiBufferSource.class, int.class, int.class}),
            at = @At("HEAD"), cancellable = true, require = 0)
    private void applyAppearance(KineticBlockEntity block, float partialTick, PoseStack poses,
                                 MultiBufferSource buffers, int light, int overlay, CallbackInfo info) {
        if (Kinetics.render(block, new RenderContext(poses, buffers, light, overlay))
                == Appearances.Result.REPLACED) info.cancel();
    }
}
