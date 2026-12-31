package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.PackLighting;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.shaderpack.programs.ProgramSet", remap = false)
abstract class IrisProgramSet {
    @ModifyArgs(method = "readProgramSource*", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/irisshaders/iris/shaderpack/programs/ProgramSource;<init>("
                    + "Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;"
                    + "Lnet/irisshaders/iris/shaderpack/programs/ProgramSet;"
                    + "Lnet/irisshaders/iris/shaderpack/properties/ShaderProperties;"
                    + "Lnet/irisshaders/iris/gl/blending/BlendModeOverride;)V"))
    private static void patchEntityInstancing(Args args) {
        args.set(1, PackLighting.extendVertex(args.get(0), args.get(1)));
    }
}
