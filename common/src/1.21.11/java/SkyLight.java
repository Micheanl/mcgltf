package github.micheanl.mcgltf;

import github.micheanl.mcgltf.mixin.LevelSky;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.dimension.DimensionType;

final class SkyLight {
    private SkyLight() {}

    static Illuminant current() {
        var renderer = (LevelSky) Minecraft.getInstance().levelRenderer;
        var sky = renderer.getLevelRenderState().skyRenderState;
        if (sky.skybox != DimensionType.Skybox.OVERWORLD) return Illuminant.DARK;
        return Illuminant.sky(sky.sunAngle, sky.moonAngle, sky.rainBrightness, sky.skyColor);
    }
}
