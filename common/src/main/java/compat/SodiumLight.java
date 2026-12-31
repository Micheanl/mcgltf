package github.micheanl.mcgltf.compat;

import github.micheanl.mcgltf.LightEmitter;
import github.micheanl.mcgltf.Model;
import github.micheanl.mcgltf.ModelInstance;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import toni.sodiumdynamiclights.SodiumDynamicLights;

public final class SodiumLight extends SodiumSource {
    private SodiumLight(Level level) {
        super(level);
    }

    public static @Nullable LightEmitter create(Level level, Model.LightType type, ModelInstance.Light light) {
        return type == Model.LightType.POINT && !Float.isFinite(light.range()) ? new SodiumLight(level) : null;
    }

    public static boolean active() {
        var lights = SodiumDynamicLights.get();
        return lights != null && lights.getLightSourcesCount() > 0;
    }

    @Override void track() { SodiumDynamicLights.updateTracking(this); }
    @Override void untrack() { SodiumDynamicLights.get().removeLightSource(this); }

    @Override
    void rebuild(LevelRenderer renderer, int x, int y, int z) {
        SodiumDynamicLights.scheduleChunkRebuild(renderer, x, y, z);
    }

    @Override public double sdl$getDynamicLightX() { return x(); }
    @Override public double sdl$getDynamicLightY() { return y(); }
    @Override public double sdl$getDynamicLightZ() { return z(); }
    @Override public @NotNull Level sdl$getDynamicLightLevel() { return level; }
    @Override public void sdl$resetDynamicLight() { reset(); }
    @Override public int sdl$getLuminance() { return luminance(); }
    @Override public void sdl$dynamicLightTick() {}

    @Override
    public boolean sdl$shouldUpdateDynamicLight() {
        var mode = SodiumDynamicLights.get().config.getDynamicLightsMode();
        return mode.isEnabled() && changed(mode.hasDelay() ? mode.getDelay() : 0);
    }
}
