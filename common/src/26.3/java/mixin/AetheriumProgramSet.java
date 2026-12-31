package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.PackLighting;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Pseudo
@Mixin(targets = "dev.spacebod.aetherium.shaders.shaderpack.programs.ProgramSet", remap = false)
abstract class AetheriumProgramSet {
    @ModifyArgs(method = "readProgramSource*", require = 0, at = @At(value = "INVOKE",
            target = "Ldev/spacebod/aetherium/shaders/shaderpack/programs/ProgramSource;<init>("
                    + "Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;"
                    + "Ldev/spacebod/aetherium/shaders/shaderpack/programs/ProgramSet;"
                    + "Ldev/spacebod/aetherium/shaders/shaderpack/properties/ShaderProperties;"
                    + "Ldev/spacebod/aetherium/shaders/gl/blending/BlendModeOverride;)V"))
    private static void patchEntityInstancing(Args args) {
        args.set(1, PackLighting.extendVertex(args.get(0), args.get(1)));
    }
}
