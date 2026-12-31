package github.micheanl.mcgltf;

import net.minecraft.client.Minecraft;
import net.minecraft.world.level.dimension.DimensionType;

final class SkyLight {
    private SkyLight() {}

    static Illuminant current() {
        var sky = Minecraft.getInstance().gameRenderer.getGameRenderState().levelRenderState.skyRenderState;
        if (sky.skybox != DimensionType.Skybox.OVERWORLD) return Illuminant.DARK;
        return Illuminant.sky(sky.sunAngle, sky.moonAngle, sky.rainBrightness, sky.skyColor);
    }
}
