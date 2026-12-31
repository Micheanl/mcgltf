package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.WorldMaterials;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
abstract class WorldPass {
    @Inject(method = "render", at = @At(value = "INVOKE", remap = false, shift = At.Shift.AFTER,
            target = "Lorg/joml/Matrix4fStack;mul(Lorg/joml/Matrix4fc;)Lorg/joml/Matrix4f;"))
    private void beginMaterials(CallbackInfo info) {
        WorldMaterials.begin();
        WorldMaterials.retainView();
    }

    // The dispatcher owns a single PreparedFrame. Wait for the game to release it.
    @Inject(method = "render", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;close()V"))
    private void finishMaterials(CallbackInfo info) {
        WorldMaterials.finish();
    }
}
