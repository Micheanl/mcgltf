package github.micheanl.mcgltf.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import github.micheanl.mcgltf.ShadowCasters;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

@Pseudo
@Mixin(targets = "dev.spacebod.aetherium.shaders.engine.ShaderPackEngine", remap = false)
abstract class ShadowPreparation {
    @WrapMethod(method = "renderShadows")
    private void includeCasters(LevelRenderer level, FeatureRenderDispatcher.PreparedFrame frame, Operation<Void> render) {
        ShadowCasters.include(() -> render.call(level, frame));
    }
}
