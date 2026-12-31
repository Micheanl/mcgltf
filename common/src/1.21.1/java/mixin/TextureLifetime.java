package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.compat.MaterialMipmaps;
import net.irisshaders.iris.pbr.texture.PBRTextureHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pbr.texture.PBRTextureManager", remap = false)
abstract class TextureLifetime {
    @Inject(method = "getOrLoadHolder", at = @At("RETURN"))
    private void filterLevels(int texture, CallbackInfoReturnable<PBRTextureHolder> result) {
        var holder = result.getReturnValue();
        if (holder != null) MaterialMipmaps.onBind(texture, holder.normalTexture(), holder.specularTexture());
    }

    @Inject(method = "onDeleteTexture", at = @At("HEAD"))
    private void releaseLevels(int texture, CallbackInfo info) {
        MaterialMipmaps.forget(texture);
    }

    @Inject(method = "clear", at = @At("HEAD"))
    private void clearLevels(CallbackInfo info) {
        MaterialMipmaps.clear();
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void closeLevels(CallbackInfo info) {
        MaterialMipmaps.clear();
    }
}
