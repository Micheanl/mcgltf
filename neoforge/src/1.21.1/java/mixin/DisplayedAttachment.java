package github.micheanl.mcgltf.neoforge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import github.micheanl.mcgltf.RenderContext;
import github.micheanl.mcgltf.neoforge.compat.Attachments;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.tacz.guns.client.renderer.item.AttachmentItemRenderer", remap = false)
abstract class DisplayedAttachment {
    @Inject(method = "renderByItem", at = @At("HEAD"), cancellable = true, require = 0)
    private void applyAppearance(ItemStack stack, ItemDisplayContext view, PoseStack poses, MultiBufferSource buffers,
                                 int light, int overlay, CallbackInfo info) {
        if (Attachments.render(stack, view, new RenderContext(poses, buffers, light, overlay))) info.cancel();
    }
}
