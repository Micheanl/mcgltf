package github.micheanl.mcgltf;

import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

final class Lightmap {
    static final int FULL_BRIGHT = LightTexture.FULL_BRIGHT;

    private Lightmap() {}

    static int pack(int block, int sky) {
        return LightTexture.pack(block, sky);
    }

    static int sample(Level level, BlockPos position, BlockState state) {
        return LevelRenderer.getLightColor(LevelRenderer.BrightnessGetter.DEFAULT, level, state, position);
    }
}
