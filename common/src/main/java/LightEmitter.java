package github.micheanl.mcgltf;

import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

public interface LightEmitter {
    @FunctionalInterface
    interface Factory {
        @Nullable LightEmitter create(Level level, Model.LightType type, ModelInstance.Light light);
    }

    record State(ModelInstance.Light light, double range,
                 double x, double y, double z, double dx, double dy, double dz) {
        public int rgb() {
            float peak = Math.max(light.red(), Math.max(light.green(), light.blue()));
            if (peak <= 0) return 0;
            return Math.round(255 * (light.red() / peak)) << 16
                    | Math.round(255 * (light.green() / peak)) << 8
                    | Math.round(255 * (light.blue() / peak));
        }
    }

    void publish(State state, double strength);
    void remove();
}
