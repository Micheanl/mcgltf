package github.micheanl.mcgltf;

import dev.coloredlight.client.ColoredLightClient;
import dev.coloredlight.client.LightTracker;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;

record LightSources(Object snapshot, Palette palette) {
    static final int WHITE = 0xffffff;
    private static final LightSources VANILLA = new LightSources(null, null);
    private static boolean wick;
    private static boolean colored;
    private static boolean unknown;

    static void initialize(Predicate<String> loaded, BiPredicate<String, String> atLeast) {
        wick = atLeast.test("wick", "1.1.2");
        colored = atLeast.test("coloredlight", "1.1.8");
        unknown = loaded.test("wick") && !wick || loaded.test("coloredlight") && !colored;
    }

    static boolean transientLights() {
        return unknown;
    }

    static LightSources current(Level level) {
        if (level != Minecraft.getInstance().level) return VANILLA;
        Object snapshot = wick ? Wick.snapshot() : null;
        var palette = colored && (!ShaderPacks.active() || WorldMaterials.available()) ? Colors.capture() : null;
        return snapshot == null && palette == null ? VANILLA : new LightSources(snapshot, palette);
    }

    private static final class Wick {
        static Object snapshot() {
            var lights = dev.wick.core.Lights.current();
            return lights.count() == 0 ? null : lights;
        }
    }

    interface Palette {
        int color(BlockPos pos);
    }

    private record Colors(LightTracker.Volume volume, int revision, float intensity) implements Palette {
        static Palette capture() {
            var config = ColoredLightClient.config();
            if (config == null || !ColoredLightClient.active() || config.intensity() <= 0) return null;
            var volume = LightTracker.volume();
            return volume == null || !volume.tinted() ? null : new Colors(volume, volume.version(), config.intensity());
        }

        @Override
        public int color(BlockPos pos) {
            int x = pos.getX();
            int y = pos.getY();
            int z = pos.getZ();
            int rgb = volume.colorAt(x, y, z);
            if (rgb == 0 && volume.farN() > 0 && !inside(x, y, z)) {
                int size = SectionPos.SECTION_HALF_SIZE;
                rgb = volume.farAt(Math.floorDiv(x, size), Math.floorDiv(y, size), Math.floorDiv(z, size));
            }
            if (rgb == 0) return WHITE;
            int r = rgb >>> 16 & 255;
            int g = rgb >>> 8 & 255;
            int b = rgb & 255;
            int peak = Math.max(r, Math.max(g, b));
            if (peak == 0) return WHITE;
            return component(r, peak) << 16 | component(g, peak) << 8 | component(b, peak);
        }

        private boolean inside(int x, int y, int z) {
            return x >= volume.originX() && x < volume.originX() + volume.sx()
                    && y >= volume.originY() && y < volume.originY() + volume.sy()
                    && z >= volume.originZ() && z < volume.originZ() + volume.sz();
        }

        private int component(int value, int peak) {
            return Math.clamp(Math.round(255f * (1 - intensity * (1 - (float) value / peak))), 0, 255);
        }
    }
}
