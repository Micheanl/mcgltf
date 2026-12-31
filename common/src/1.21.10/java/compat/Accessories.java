package github.micheanl.mcgltf.compat;

import com.mojang.blaze3d.vertex.PoseStack;
import github.micheanl.mcgltf.Attachment;
import github.micheanl.mcgltf.RenderContext;
import io.wispforest.accessories.api.client.AccessoriesRenderStateKeys;
import io.wispforest.accessories.api.client.AccessoryRenderState;
import io.wispforest.accessories.api.client.RenderStateStorage;
import io.wispforest.accessories.api.client.renderers.AccessoryRenderer;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import org.jetbrains.annotations.Nullable;

@FunctionalInterface
public interface Accessories extends AccessoryRenderer {
    @Nullable Attachment resolve(AccessoryRenderState accessory, EntityModel<?> model, LivingEntityRenderState state);

    @Override
    default <S extends LivingEntityRenderState> void render(AccessoryRenderState accessory, S state,
            EntityModel<S> model, PoseStack poses, SubmitNodeCollector collector) {
        var attachment = resolve(accessory, model, state);
        if (attachment == null) return;
        Integer light = state instanceof RenderStateStorage storage
                ? storage.getStateData(AccessoriesRenderStateKeys.LIGHT) : null;
        int overlay = LivingEntityRenderer.getOverlayCoords(state, 0);
        attachment.render(new RenderContext(poses, collector, light != null ? light : state.lightCoords, overlay));
    }
}
