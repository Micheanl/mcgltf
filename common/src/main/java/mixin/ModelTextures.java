package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.TextureResources;
import java.util.Optional;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.packs.resources.Resource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MultiPackResourceManager.class)
abstract class ModelTextures {
    @Inject(method = "getResource", at = @At("HEAD"), cancellable = true)
    private void findModelTexture(@Coerce Object id, CallbackInfoReturnable<Optional<Resource>> result) {
        var texture = TextureResources.find(id);
        if (texture != null) {
            result.setReturnValue(Optional.of(texture));
        }
    }
}
