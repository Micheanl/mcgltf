package github.micheanl.mcgltf.compat;

import ca.fxco.moreculling.utils.CullingUtils;
import github.micheanl.mcgltf.Attachment.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;

public final class MoreCulling {
    private MoreCulling() {}

    public static Anchor exposedFace(BlockGetter level, BlockPos position, Direction face) {
        var block = position.immutable();
        var neighbor = block.relative(face);
        return poses -> CullingUtils.shouldDrawSideCulling(level.getBlockState(block), level.getBlockState(neighbor),
                level, block, face, neighbor);
    }
}
