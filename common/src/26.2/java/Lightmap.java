package github.micheanl.mcgltf;

import net.minecraft.core.BlockPos;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

final class Lightmap {
    static final int FULL_BRIGHT = LightCoordsUtil.FULL_BRIGHT;

    private Lightmap() {}

    static int pack(int block, int sky) {
        return LightCoordsUtil.pack(block, sky);
    }

    static int sample(Level level, BlockPos position, BlockState state) {
        return LightCoordsUtil.getLightCoords(LightCoordsUtil.BrightnessGetter.DEFAULT, level, state, position);
    }
}
