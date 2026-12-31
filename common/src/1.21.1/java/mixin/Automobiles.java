package github.micheanl.mcgltf.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import github.micheanl.mcgltf.Appearances;
import github.micheanl.mcgltf.RenderContext;
import github.micheanl.mcgltf.WorldSpace;
import github.micheanl.mcgltf.compat.Automobility;
import io.github.foundationgames.automobility.automobile.render.BaseModel;
import io.github.foundationgames.automobility.automobile.render.RenderableAutomobile;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "io.github.foundationgames.automobility.automobile.render.AutomobileRenderer")
abstract class Automobiles {
    @Inject(method = "render", at = @At("HEAD"), cancellable = true, require = 0)
    private static void applyAppearance(PoseStack poses, MultiBufferSource buffers, int light, int overlay,
                                        float partialTick, RenderableAutomobile vehicle, CallbackInfo info) {
        if (Automobility.render(vehicle, partialTick, new RenderContext(poses, buffers, light, overlay))
                == Appearances.Result.REPLACED) info.cancel();
    }

    @WrapOperation(method = "render", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/model/Model;renderToBuffer(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V"))
    private static void renderPart(Model model, PoseStack poses, VertexConsumer vertices, int light, int overlay,
                                   int color, Operation<Void> original,
                                   @Local(argsOnly = true) RenderableAutomobile vehicle,
                                   @Local(argsOnly = true) MultiBufferSource buffers,
                                   @Local(argsOnly = true) float partialTick,
                                   @Share("parts") LocalRef<Automobility.Parts> parts) {
        if (parts.get() == null) parts.set(new Automobility.Parts(vehicle, partialTick));
        var layer = parts.get().prepare(model);
        if (parts.get().original(model)) original.call(model, poses, vertices, light, overlay, color);
        if (layer != null) {
            var context = new RenderContext(poses, buffers, light, overlay);
            var space = vehicle instanceof Entity entity ? WorldSpace.entity(entity, context, false) : null;
            layer.submit(context, space, null);
        }
    }

    @WrapWithCondition(method = "render", require = 0, at = @At(value = "INVOKE",
            target = "Lio/github/foundationgames/automobility/automobile/render/BaseModel;doOtherLayerRender(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)V"))
    private static boolean keepLayers(BaseModel model, PoseStack poses, MultiBufferSource buffers, int light, int overlay,
                                      @Share("parts") LocalRef<Automobility.Parts> parts) {
        return parts.get() == null || parts.get().original(model);
    }
}
