package github.micheanl.mcgltf.neoforge.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.vertex.PoseStack;
import github.micheanl.mcgltf.RenderContext;
import github.micheanl.mcgltf.neoforge.compat.Vehicle;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.Entity;
import net.neoforged.fml.ModList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(EntityRenderDispatcher.class)
abstract class Vehicles {
    @Unique
    private final boolean vehiclesAvailable = ModList.get().isLoaded("superbwarfare");

    @WrapWithCondition(method = "render", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/EntityRenderer;render(Lnet/minecraft/world/entity/Entity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V"))
    private boolean useEntityRenderer(EntityRenderer<?> renderer, Entity entity, float yaw, float partialTick,
                                      PoseStack poses, MultiBufferSource buffers, int light) {
        return !vehiclesAvailable || !Vehicle.render(entity, partialTick,
                new RenderContext(poses, buffers, light, OverlayTexture.NO_OVERLAY));
    }
}
