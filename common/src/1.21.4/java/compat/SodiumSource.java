package github.micheanl.mcgltf.compat;

import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;
import toni.sodiumdynamiclights.DynamicLightSource;

abstract class SodiumSource extends MovingLight implements DynamicLightSource {
    public static final String ID = "sodiumdynamiclights";
    public static final String MINIMUM = "1.0.9";

    SodiumSource(Level level) {
        super(level);
    }

    @Override
    public boolean sodiumdynamiclights$updateDynamicLight(@NotNull LevelRenderer renderer) {
        return sdl$shouldUpdateDynamicLight() && update(renderer);
    }

    @Override
    public void sodiumdynamiclights$scheduleTrackedChunksRebuild(@NotNull LevelRenderer renderer) {
        clear(renderer);
    }
}
