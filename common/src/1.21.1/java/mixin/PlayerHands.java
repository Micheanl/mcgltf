package github.micheanl.mcgltf.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import github.micheanl.mcgltf.Integrations;
import github.micheanl.mcgltf.RenderContext;
import github.micheanl.mcgltf.compat.PlayerItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemInHandRenderer.class)
abstract class PlayerHands {
    @Inject(method = "renderItem", at = @At("HEAD"), cancellable = true)
    private void applyHeldItem(LivingEntity holder, ItemStack stack, ItemDisplayContext view, boolean left,
                               PoseStack poses, MultiBufferSource buffers, int light, CallbackInfo info) {
        if (!Integrations.playerModels() || !(holder instanceof Player)) return;
        float partialTick = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        if (PlayerItems.held(holder, stack, view, partialTick,
                new RenderContext(poses, buffers, light, OverlayTexture.NO_OVERLAY))) info.cancel();
    }
}
