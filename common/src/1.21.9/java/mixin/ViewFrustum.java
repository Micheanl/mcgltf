package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.Visibility;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelRenderer.class)
abstract class ViewFrustum implements Visibility {
    @Unique private Frustum view;

    @Inject(method = "prepareCullFrustum", at = @At("RETURN"))
    private void rememberFrustum(CallbackInfoReturnable<Frustum> result) {
        view = result.getReturnValue();
    }

    @Override
    public Frustum viewFrustum() {
        return view;
    }
}
