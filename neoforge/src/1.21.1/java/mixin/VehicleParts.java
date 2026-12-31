package github.micheanl.mcgltf.neoforge.mixin;

import github.micheanl.mcgltf.Appearances;
import github.micheanl.mcgltf.neoforge.compat.ImmersiveVehicles;
import minecrafttransportsimulator.baseclasses.TransformationMatrix;
import minecrafttransportsimulator.entities.components.AEntityD_Definable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "minecrafttransportsimulator.entities.components.AEntityD_Definable", remap = false)
abstract class VehicleParts {
    @Unique
    private boolean replaced;

    @Inject(method = "renderModel", at = @At("HEAD"), cancellable = true, require = 0)
    private void applyAppearance(TransformationMatrix transform, boolean blending, float partialTick, CallbackInfo info) {
        if (!blending) {
            var entity = (AEntityD_Definable<?>) (Object) this;
            var vehicle = new ImmersiveVehicles(entity, partialTick);
            replaced = vehicle.render(transform) == Appearances.Result.REPLACED;
        }
        if (replaced) info.cancel();
        if (blending) replaced = false;
    }
}
