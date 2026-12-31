package github.micheanl.mcgltf;

import net.minecraft.client.Minecraft;
import net.minecraft.world.level.dimension.DimensionType;

final class SkyLight {
    private SkyLight() {}

    static Illuminant current() {
        var sky = Minecraft.getInstance().gameRenderer.gameRenderState().levelRenderState.skyRenderState;
        if (sky.skybox != DimensionType.Skybox.OVERWORLD) return Illuminant.DARK;
        var color = sky.skyColor;
        return Illuminant.sky(sky.sunAngle, sky.moonAngle, sky.rainBrightness, color.x(), color.y(), color.z());
    }
}
