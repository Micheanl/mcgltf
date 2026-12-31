package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.PackLighting;
import github.micheanl.mcgltf.compat.IrisInstances;
import net.irisshaders.iris.gl.sampler.GlSampler;
import net.irisshaders.iris.gl.sampler.SamplerHolder;
import net.minecraft.client.renderer.texture.AbstractTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.samplers.IrisSamplers", remap = false)
abstract class IrisSamplersHook {
    @Inject(method = "addLevelSamplers(Lnet/irisshaders/iris/gl/sampler/SamplerHolder;"
            + "Lnet/irisshaders/iris/pipeline/WorldRenderingPipeline;"
            + "Lnet/minecraft/client/renderer/texture/AbstractTexture;ZZZ)V",
            at = @At("RETURN"), require = 0)
    private static void bindInstanceTransforms(@Coerce Object target, @Coerce Object pipeline, AbstractTexture white,
                                               boolean texture, boolean light, boolean overlay, CallbackInfo info) {
        if (target instanceof SamplerHolder holder && holder.hasSampler(PackLighting.INSTANCE_SAMPLER)) {
            holder.addDynamicSampler(IrisInstances::texture, GlSampler.NEAREST, PackLighting.INSTANCE_SAMPLER);
        }
    }
}
