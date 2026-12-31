package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.WorldLighting;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
abstract class BlockChanges {
    @Inject(method = "sendBlockUpdated", at = @At("RETURN"))
    private void updateBlock(BlockPos pos, BlockState before, BlockState after, int flags, CallbackInfo info) {
        WorldLighting.blockChanged(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
    }

    @Inject(method = "setSectionDirtyWithNeighbors", at = @At("RETURN"))
    private void updateSection(int x, int y, int z, CallbackInfo info) {
        WorldLighting.invalidate(x, z);
    }

    @Inject(method = {"onChunkLoaded", "unload"}, at = @At("RETURN"))
    private void changeChunks(CallbackInfo info) {
        WorldLighting.invalidate();
    }
}
