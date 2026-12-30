package github.micheanl.mcgltf;

import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

final class Lightmap {
    static final int FULL_BRIGHT = LightTexture.FULL_BRIGHT;

    private Lightmap() {}

    static int sample(Level level, BlockPos position) {
        return LevelRenderer.getLightColor(level, position);
    }
}
