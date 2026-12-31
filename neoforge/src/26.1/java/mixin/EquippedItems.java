package github.micheanl.mcgltf.neoforge.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.vertex.PoseStack;
import github.micheanl.mcgltf.Integrations;
import github.micheanl.mcgltf.RenderContext;
import github.micheanl.mcgltf.compat.PlayerItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemInHandLayer.class)
abstract class EquippedItems {
    @WrapWithCondition(method = "submitArmWithItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/item/ItemStackRenderState;submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;III)V"))
    private boolean useHeldItem(ItemStackRenderState item, PoseStack poses, SubmitNodeCollector collector,
                                int light, int overlay, int outline, ArmedEntityRenderState actor,
                                ItemStackRenderState hand, ItemStack stack, HumanoidArm arm) {
        if (!Integrations.playerModels() || !(actor instanceof AvatarRenderState avatar) || outline != 0) return true;
        var level = Minecraft.getInstance().level;
        var owner = level == null ? null : level.getEntity(avatar.id);
        if (owner == null || stack.isEmpty()) return true;
        boolean left = arm == HumanoidArm.LEFT;
        var view = left ? ItemDisplayContext.THIRD_PERSON_LEFT_HAND : ItemDisplayContext.THIRD_PERSON_RIGHT_HAND;
        var state = new PlayerItems(avatar.ageInTicks, avatar.attackTime, avatar.ticksUsingItem(arm),
                avatar.isCrouching, avatar.isPassenger, left, false);
        return !state.render(owner, stack, view, new RenderContext(poses, collector, light, overlay));
    }
}
