package github.micheanl.mcgltf.neoforge.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.client.model.BedrockGunModel;
import github.micheanl.mcgltf.RenderContext;
import github.micheanl.mcgltf.neoforge.compat.Guns;
import github.micheanl.mcgltf.neoforge.compat.Skeleton;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Desc;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.tacz.guns.client.model.BedrockGunModel", remap = false)
abstract class HeldGun {
    @Unique private Skeleton skeleton;

    @WrapMethod(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemStack;"
            + "Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;"
            + "IIFFFFLnet/minecraft/client/renderer/MultiBufferSource;)V")
    private void captureParts(PoseStack poses, ItemStack stack, ItemDisplayContext view, RenderType type, int light,
                              int overlay, float red, float green, float blue, float alpha, MultiBufferSource buffers,
                              Operation<Void> render) {
        if (buffers == null || !Guns.bound(stack, view)) {
            render.call(poses, stack, view, type, light, overlay, red, green, blue, alpha, buffers);
            return;
        }
        if (skeleton == null) skeleton = new Skeleton((BedrockGunModel) (Object) this);
        try (var frame = skeleton.begin(poses)) {
            render.call(poses, stack, view, type, light, overlay, red, green, blue, alpha, buffers);
            frame.submit(stack, view, new RenderContext(poses, buffers, light, overlay));
        }
    }

    @Inject(target = @Desc(value = "render", args = {PoseStack.class, ItemStack.class, ItemDisplayContext.class,
            RenderType.class, int.class, int.class, MultiBufferSource.class}),
            at = @At("HEAD"), cancellable = true, require = 0)
    private void applyAppearance(PoseStack poses, ItemStack stack, ItemDisplayContext view, RenderType type,
                                 int light, int overlay, MultiBufferSource buffers, CallbackInfo info) {
        if (view.firstPerson() && buffers != null && Guns.render(stack, view,
                new RenderContext(poses, buffers, light, overlay))) info.cancel();
    }
}
