package github.micheanl.mcgltf;

import dev.lambdaurora.lambdynlights.api.DynamicLightsContext;
import dev.lambdaurora.lambdynlights.api.DynamicLightsInitializer;
import dev.lambdaurora.lambdynlights.api.behavior.DynamicLightBehavior;
import dev.lambdaurora.lambdynlights.api.behavior.DynamicLightBehaviorManager;
import java.lang.ref.WeakReference;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;

public final class LambLights implements DynamicLightsInitializer {
    @Override
    public void onInitializeDynamicLights(@NotNull DynamicLightsContext context) {
        var manager = context.dynamicLightBehaviorManager();
        WorldLighting.install((level, type, light) -> type == Model.LightType.DIRECTIONAL
                ? null : new ColoredSource(manager, level, type == Model.LightType.SPOT));
    }

    public static final class ColoredSource implements DynamicLightBehavior, LightEmitter {
        private final DynamicLightBehaviorManager manager;
        private final WeakReference<Level> level;
        private final boolean spot;
        private volatile Cone current;
        private volatile BoundingBox bounds;
        private Cone observed;

        private record Cone(State state, double strength, double inner, double outer, int rgb) {}

        private ColoredSource(DynamicLightBehaviorManager manager, Level level, boolean spot) {
            this.manager = manager;
            this.level = new WeakReference<>(level);
            this.spot = spot;
        }

        @Override
        public void publish(State state, double strength) {
            var previous = current;
            if (previous != null && previous.strength == strength && previous.state.equals(state)) return;
            int x = Mth.floor(state.x());
            int y = Mth.floor(state.y());
            int z = Mth.floor(state.z());
            bounds = new BoundingBox(x, y, z, x + 1, y + 1, z + 1);
            current = new Cone(state, strength, Math.cos(state.light().innerConeAngle()),
                    Math.max(0, Math.cos(state.light().outerConeAngle())), state.rgb());
            if (previous == null) manager.add(this);
        }

        @Override
        public void remove() {
            if (current == null) return;
            manager.remove(this);
            current = null;
            observed = null;
        }

        public int color() {
            var light = current;
            return light == null ? 0 : light.rgb;
        }

        @Override
        public double lightAtPos(@NotNull BlockPos pos, double falloffRatio) {
            var light = current;
            if (light == null) return 0;
            var state = light.state;
            double x = pos.getX() + 0.5 - state.x();
            double y = pos.getY() + 0.5 - state.y();
            double z = pos.getZ() + 0.5 - state.z();
            double distance = Math.sqrt(x * x + y * y + z * z);
            if (distance >= state.range()) return 0;
            double value = Math.max(0, Math.min(Level.MAX_BRIGHTNESS, light.strength) - distance * falloffRatio);
            if (!spot || distance == 0) return value;
            double angle = (state.dx() * x + state.dy() * y + state.dz() * z) / distance;
            if (angle <= light.outer) return 0;
            if (angle >= light.inner) return value;
            double cone = (angle - light.outer) / (light.inner - light.outer);
            return value * cone * cone;
        }

        @Override
        public @NotNull BoundingBox getBoundingBox() {
            return bounds;
        }

        @Override
        public boolean hasChanged() {
            var light = current;
            if (observed == light) return false;
            observed = light;
            return true;
        }

        @Override
        public boolean isRemoved() {
            var world = level.get();
            return current == null || world == null || world != Minecraft.getInstance().level;
        }
    }
}
