package github.micheanl.mcgltf.compat;

import github.micheanl.mcgltf.LightEmitter;
import github.micheanl.mcgltf.Model;
import github.micheanl.mcgltf.ModelInstance;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.thinkingstudio.ryoamiclights.DynamicLightSource;
import org.thinkingstudio.ryoamiclights.RyoamicLights;

public final class RyoamicLight extends MovingLight implements DynamicLightSource {
    public static final String ID = "ryoamiclights";
    public static final String MINIMUM = "0.2.11";

    private RyoamicLight(Level level) {
        super(level);
    }

    public static @Nullable LightEmitter create(Level level, Model.LightType type, ModelInstance.Light light) {
        return type == Model.LightType.POINT && !Float.isFinite(light.range()) ? new RyoamicLight(level) : null;
    }

    public static boolean active() {
        var lights = RyoamicLights.get();
        return lights != null && lights.getLightSourcesCount() > 0;
    }

    @Override void track() { RyoamicLights.updateTracking(this); }
    @Override void untrack() { RyoamicLights.get().removeLightSource(this); }

    @Override
    void rebuild(LevelRenderer renderer, int x, int y, int z) {
        RyoamicLights.scheduleChunkRebuild(renderer, x, y, z);
    }

    @Override public double ryoamicLights$getDynamicLightX() { return x(); }
    @Override public double ryoamicLights$getDynamicLightY() { return y(); }
    @Override public double ryoamicLights$getDynamicLightZ() { return z(); }
    @Override public @NotNull Level ryoamicLights$getDynamicLightWorld() { return level; }
    @Override public void ryoamicLights$resetDynamicLight() { reset(); }
    @Override public int ryoamicLights$getLuminance() { return luminance(); }
    @Override public void ryoamicLights$dynamicLightTick() {}

    @Override
    public boolean ryoamicLights$shouldUpdateDynamicLight() {
        var mode = RyoamicLights.get().config.getDynamicLightsMode();
        return mode.isEnabled() && changed(mode.hasDelay() ? mode.getDelay() : 0);
    }

    @Override
    public boolean ryoamiclights$updateDynamicLight(@NotNull LevelRenderer renderer) {
        return ryoamicLights$shouldUpdateDynamicLight() && update(renderer);
    }

    @Override
    public void ryoamiclights$scheduleTrackedChunksRebuild(@NotNull LevelRenderer renderer) {
        clear(renderer);
    }
}
