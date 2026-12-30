package github.micheanl.mcgltf;

import net.minecraft.util.LightCoordsUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

final class Lightmap {
    static final int FULL_BRIGHT = LightCoordsUtil.FULL_BRIGHT;

    private Lightmap() {}

    static int sample(Level level, BlockPos position) {
        return LightCoordsUtil.getLightCoords(level, position);
    }
}
