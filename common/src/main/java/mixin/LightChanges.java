package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.WorldLighting;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientChunkCache.class)
abstract class LightChanges {
    @Inject(method = "onLightUpdate", at = @At("RETURN"))
    private void updateLight(LightLayer layer, SectionPos section, CallbackInfo info) {
        WorldLighting.invalidate(section.x(), section.z());
    }
}
