package github.micheanl.mcgltf.mixin;

import dev.spacebod.aetherium.shaders.engine.ShaderPackEngine;
import dev.spacebod.aetherium.shaders.shaderpack.loading.ProgramId;
import dev.spacebod.aetherium.shaders.shaderpack.programs.ProgramSet;
import dev.spacebod.aetherium.shaders.shaderpack.programs.ProgramSource;
import github.micheanl.mcgltf.PackScene;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(value = ShaderPackEngine.class, remap = false)
abstract class AetheriumScene {
    @Shadow private ProgramSet programs;

    @Inject(method = "finishLoad", at = @At("RETURN"), require = 0)
    private void inspectPack(CallbackInfo info) {
        if (programs == null) return;
        var entities = programs.get(ProgramId.Entities).flatMap(ProgramSource::getFragmentSource).orElse(null);
        var hand = programs.get(ProgramId.Hand).flatMap(ProgramSource::getFragmentSource).orElse(null);
        PackScene.inspect(entities, hand);
    }

    @Inject(method = "disable", at = @At("HEAD"), require = 0)
    private void clearPack(CallbackInfo info) {
        PackScene.clear();
    }
}
