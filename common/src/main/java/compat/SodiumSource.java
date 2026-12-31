package github.micheanl.mcgltf.compat;

import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;
import toni.sodiumdynamiclights.DynamicLightSource;

abstract class SodiumSource extends MovingLight implements DynamicLightSource {
    public static final String ID = "sodium_dynamic_lights";
    public static final String MINIMUM = "2.0.1";

    SodiumSource(Level level) {
        super(level);
    }

    @Override
    public boolean sodium_dynamic_lights$updateDynamicLight(@NotNull LevelRenderer renderer) {
        return sdl$shouldUpdateDynamicLight() && update(renderer);
    }

    @Override
    public void sodium_dynamic_lights$scheduleTrackedChunksRebuild(@NotNull LevelRenderer renderer) {
        clear(renderer);
    }
}
