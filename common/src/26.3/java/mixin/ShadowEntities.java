package github.micheanl.mcgltf.mixin;

import com.mojang.renderpearl.api.commands.RenderPass;
import github.micheanl.mcgltf.ShadowCasters;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Pseudo
@Mixin(targets = "dev.spacebod.aetherium.shaders.engine.ShadowFrame", remap = false)
abstract class ShadowEntities {
    @ModifyArg(method = {"drawTerrain", "drawEntities"}, index = 1, require = 2, at = @At(value = "INVOKE",
            target = "Ldev/spacebod/aetherium/shaders/engine/EntityPhases;drawTranslucentEntities("
                    + "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;"
                    + "Lcom/mojang/renderpearl/api/commands/RenderPass;)V"))
    private RenderPass includeGeometry(RenderPass pass) {
        ShadowCasters.submit(pass);
        return pass;
    }
}
