package github.micheanl.mcgltf;

import net.minecraft.client.Minecraft;

final class SkyLight {
    private SkyLight() {}

    static Illuminant current() {
        var client = Minecraft.getInstance();
        var level = client.level;
        if (level == null || !level.dimensionType().hasSkyLight()) return Illuminant.DARK;
        var camera = client.gameRenderer.getMainCamera();
        float tick = camera.getPartialTickTime();
        float sun = level.getSunAngle(tick);
        var sky = level.getSkyColor(camera.getPosition(), tick);
        return Illuminant.sky(sun, sun + (float) Math.PI, 1 - level.getRainLevel(tick),
                (float) sky.x, (float) sky.y, (float) sky.z);
    }
}
