package github.micheanl.mcgltf.neoforge.mixin;

import github.micheanl.mcgltf.compat.bbs.Entrypoints;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "mchorse.bbs_mod.BBSMod", remap = false)
abstract class StudioRegistration {
    @Inject(method = "onInitialize", at = @At("HEAD"), require = 0)
    private void registerForms(CallbackInfo info) {
        Entrypoints.connect();
    }
}
