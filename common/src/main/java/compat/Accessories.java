package github.micheanl.mcgltf.compat;

import com.mojang.blaze3d.vertex.PoseStack;
import github.micheanl.mcgltf.Attachment;
import github.micheanl.mcgltf.RenderContext;
import io.wispforest.accessories.api.client.AccessoryRenderer;
import io.wispforest.accessories.api.slot.SlotReference;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

@FunctionalInterface
public interface Accessories extends AccessoryRenderer {
    @Nullable Attachment resolve(ItemStack stack, SlotReference slot, EntityModel<?> model, float partialTick);

    @Override
    default <M extends LivingEntity> void render(ItemStack stack, SlotReference slot, PoseStack poses,
            EntityModel<M> model, MultiBufferSource buffers, int light, float swing, float amplitude,
            float partialTick, float age, float yaw, float pitch) {
        var attachment = resolve(stack, slot, model, partialTick);
        if (attachment == null) return;
        int overlay = LivingEntityRenderer.getOverlayCoords(slot.entity(), 0);
        attachment.render(new RenderContext(poses, buffers, light, overlay));
    }
}
