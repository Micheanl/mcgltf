package github.micheanl.mcgltf.neoforge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import github.micheanl.mcgltf.neoforge.compat.Skeleton;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.tacz.guns.client.model.bedrock.BedrockPart", remap = false)
abstract class GunPart {
    @Inject(method = "compile", at = @At("HEAD"))
    private void capturePlacement(PoseStack.Pose pose, VertexConsumer vertices, int light, int overlay,
                                  float red, float green, float blue, float alpha, CallbackInfo info) {
        Skeleton.capture((BedrockPart) (Object) this, pose);
    }
}
