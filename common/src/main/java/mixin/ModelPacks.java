package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.Appearances;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.renderer.texture.TextureManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(TextureManager.class)
abstract class ModelPacks {
    @Inject(method = "reload", at = @At("RETURN"), cancellable = true)
    private void watchReload(CallbackInfoReturnable<CompletableFuture<Void>> result) {
        result.setReturnValue(result.getReturnValue().thenRun(Appearances::invalidate));
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void closeModels(CallbackInfo info) {
        Appearances.release();
    }
}
