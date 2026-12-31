package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.PackScene;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.shaderpack.loading.ProgramId;
import net.irisshaders.iris.shaderpack.programs.ProgramSet;
import net.irisshaders.iris.shaderpack.programs.ProgramSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(value = IrisRenderingPipeline.class, remap = false)
abstract class IrisScene {
    @Inject(method = "<init>(Lnet/irisshaders/iris/shaderpack/programs/ProgramSet;)V", at = @At("RETURN"), require = 0)
    private void inspectPack(ProgramSet programs, CallbackInfo info) {
        var entities = programs.get(ProgramId.Entities).flatMap(ProgramSource::getFragmentSource).orElse(null);
        var hand = programs.get(ProgramId.Hand).flatMap(ProgramSource::getFragmentSource).orElse(null);
        PackScene.inspect(entities, hand);
    }

    @Inject(method = "destroy", at = @At("HEAD"), require = 0)
    private void clearPack(CallbackInfo info) {
        PackScene.clear();
    }
}
