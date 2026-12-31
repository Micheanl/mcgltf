package github.micheanl.mcgltf.mixin;

import com.mojang.blaze3d.opengl.GlTexture;
import github.micheanl.mcgltf.PackScene;
import github.micheanl.mcgltf.compat.WorldEnvironment;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.shaderpack.properties.PackShadowDirectives;
import net.irisshaders.iris.shadows.ShadowRenderTargets;
import net.irisshaders.iris.targets.RenderTargets;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(value = IrisRenderingPipeline.class, remap = false)
abstract class IrisTargets {
    @Shadow @Final private RenderTargets renderTargets;
    @Shadow @Final private PackShadowDirectives shadowDirectives;
    @Shadow private ShadowRenderTargets shadowRenderTargets;

    @Unique
    private int mcgltf$shadowTex() {
        var targets = shadowRenderTargets;
        if (targets == null) return 0;
        var depth = targets.getDepthTexture();
        return depth instanceof GlTexture gl ? gl.glId() : 0;
    }

    @Unique
    private int mcgltf$colorTex() {
        if (renderTargets == null || renderTargets.getRenderTargetCount() == 0) return 0;
        var target = renderTargets.get(0);
        return target == null ? 0 : target.getMainTexture();
    }

    @Unique
    private int mcgltf$depthTex() {
        if (renderTargets == null) return 0;
        var depth = renderTargets.getDepthTextureNoTranslucents();
        return depth instanceof GlTexture gl ? gl.glId() : 0;
    }

    @Inject(method = "beginLevelRendering", at = @At("RETURN"), require = 0)
    private void registerShadowSource(CallbackInfo info) {
        float dist = shadowDirectives == null ? 0f : shadowDirectives.getDistance();
        int res = shadowDirectives == null ? 0 : shadowDirectives.getResolution();
        PackScene.shadowSource(this::mcgltf$shadowTex, dist, res);
    }

    @Inject(method = "beginTranslucents", at = @At("RETURN"), require = 0)
    private void capturePreTranslucent(CallbackInfo info) {
        if (renderTargets == null) return;
        PackScene.sceneTargets(mcgltf$colorTex(), mcgltf$depthTex(),
                renderTargets.getCurrentWidth(), renderTargets.getCurrentHeight());
    }

    @Inject(method = "finalizeLevelRendering", at = @At("HEAD"), require = 0)
    private void captureEnvironmentFrame(CallbackInfo info) {
        if (renderTargets == null || PackScene.encoding() == null) return;
        WorldEnvironment.captureWorldFrame(mcgltf$colorTex(), mcgltf$depthTex(),
                renderTargets.getCurrentWidth(), renderTargets.getCurrentHeight());
    }

    @Inject(method = "destroy", at = @At("HEAD"), require = 0)
    private void releaseEnvironment(CallbackInfo info) {
        WorldEnvironment.invalidateFrame();
    }
}
