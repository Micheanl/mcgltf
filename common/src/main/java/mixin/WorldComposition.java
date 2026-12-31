package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.WorldMaterials;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
abstract class WorldComposition {
    @Inject(method = "renderLevel", at = @At("RETURN"), order = 1200)
    private void afterWorldComposite(CallbackInfo info) {
        WorldMaterials.composite();
    }
}
