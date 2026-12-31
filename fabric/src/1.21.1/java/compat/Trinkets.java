package github.micheanl.mcgltf.compat;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.emi.trinkets.api.SlotReference;
import dev.emi.trinkets.api.client.TrinketRenderer;
import github.micheanl.mcgltf.Attachment;
import github.micheanl.mcgltf.RenderContext;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

@FunctionalInterface
public interface Trinkets extends TrinketRenderer {
    @Nullable Attachment resolve(ItemStack stack, SlotReference slot, EntityModel<?> model,
                                 LivingEntity entity, float partialTick);

    @Override
    default void render(ItemStack stack, SlotReference slot, EntityModel<? extends LivingEntity> model,
            PoseStack poses, MultiBufferSource buffers, int light, LivingEntity entity, float swing,
            float amplitude, float partialTick, float age, float yaw, float pitch) {
        var attachment = resolve(stack, slot, model, entity, partialTick);
        if (attachment == null) return;
        int overlay = LivingEntityRenderer.getOverlayCoords(entity, 0);
        attachment.render(new RenderContext(poses, buffers, light, overlay));
    }
}
