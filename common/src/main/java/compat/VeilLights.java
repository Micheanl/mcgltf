package github.micheanl.mcgltf.compat;

import foundry.veil.api.client.render.light.data.DirectionalLightData;
import foundry.veil.api.client.render.light.data.LightData;
import foundry.veil.api.client.render.light.data.PointLightData;
import foundry.veil.api.client.render.light.data.SpotLightData;
import foundry.veil.api.client.render.light.renderer.LightRenderHandle;
import foundry.veil.api.client.render.light.renderer.LightRenderer;
import github.micheanl.mcgltf.LightEmitter;
import github.micheanl.mcgltf.Model;
import github.micheanl.mcgltf.ModelInstance;
import java.util.Objects;
import net.minecraft.world.level.Level;

public record VeilLights(LightRenderer renderer, float unboundedRange) implements LightEmitter.Factory {
    public VeilLights {
        Objects.requireNonNull(renderer);
        if (!Float.isFinite(unboundedRange) || unboundedRange <= 0) {
            throw new IllegalArgumentException("Expected a positive finite fallback range");
        }
    }

    @Override
    public LightEmitter create(Level level, Model.LightType type, ModelInstance.Light light) {
        return new Source(switch (type) {
            case POINT -> new PointLightData();
            case SPOT -> new SpotLightData();
            case DIRECTIONAL -> new DirectionalLightData();
        });
    }

    private final class Source implements LightEmitter {
        private final LightData data;
        private LightRenderHandle<LightData> handle;
        private State previous;
        private double brightness;

        Source(LightData data) {
            this.data = data;
        }

        @Override
        public void publish(State state, double strength) {
            if (handle != null && !handle.isValid()) handle = null;
            if (handle != null && brightness == strength && state.equals(previous)) return;
            var light = state.light();
            float range = Double.isFinite(state.range()) ? (float) Math.min(state.range(), Float.MAX_VALUE) : unboundedRange;
            data.setColor(light.red(), light.green(), light.blue()).setBrightness((float) Math.min(strength, Float.MAX_VALUE));
            float dx = (float) state.dx();
            float dy = (float) state.dy();
            float dz = (float) state.dz();
            switch (data) {
                case PointLightData point -> point.setPosition(state.x(), state.y(), state.z()).setRadius(range);
                case SpotLightData spot -> {
                    spot.getPositionMutable().set(state.x(), state.y(), state.z());
                    // Veil transforms world directions into the cone's positive Z axis.
                    spot.getOrientationMutable().rotationTo(dx, dy, dz, 0, 0, 1);
                    spot.setDistance(range).setSize(light.outerConeAngle())
                            .setAngle(light.outerConeAngle() - light.innerConeAngle());
                }
                case DirectionalLightData directional -> directional.setDirection(dx, dy, dz);
                default -> throw new IllegalStateException("Unsupported Veil light " + data.getType());
            }
            if (handle == null) handle = renderer.addLight(data);
            else handle.markDirty();
            previous = state;
            brightness = strength;
        }

        @Override
        public void remove() {
            if (handle != null && handle.isValid()) handle.free();
            handle = null;
            previous = null;
        }
    }
}
