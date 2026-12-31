package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.WorldMaterials;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
abstract class WorldPass {
    @Inject(method = "renderLevel", at = @At(value = "INVOKE", remap = false, shift = At.Shift.AFTER,
            target = "Lorg/joml/Matrix4fStack;mul(Lorg/joml/Matrix4fc;)Lorg/joml/Matrix4f;"))
    private void beginMaterials(CallbackInfo info) {
        WorldMaterials.begin();
    }

    // Iris finishes its world composite at the same boundary, at the default injection order.
    @Inject(method = "renderLevel", order = 1200, at = @At(value = "INVOKE", remap = false,
            target = "Lorg/joml/Matrix4fStack;popMatrix()Lorg/joml/Matrix4fStack;"))
    private void finishMaterials(CallbackInfo info) {
        WorldMaterials.finish();
    }
}
