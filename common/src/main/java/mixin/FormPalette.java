package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.compat.bbs.Assets;
import mchorse.bbs_mod.forms.sections.ExtraFormSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "mchorse.bbs_mod.forms.sections.ExtraFormSection", remap = false)
abstract class FormPalette {
    @Inject(method = "initiate", at = @At("RETURN"), require = 0)
    private void addModels(CallbackInfo info) {
        var section = (ExtraFormSection) (Object) this;
        Assets.registerLegacy(section.getCategories());
    }
}
