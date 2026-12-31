package github.micheanl.mcgltf.neoforge.compat;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import github.micheanl.mcgltf.Appearances;
import github.micheanl.mcgltf.RenderContext;
import github.micheanl.mcgltf.Socket;
import github.micheanl.mcgltf.WorldSpace;
import java.util.Optional;
import java.util.function.ToDoubleFunction;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import org.joml.Matrix4d;
import org.joml.Matrix4f;

public record Vehicle(VehicleEntity entity, float partialTick) {
    private static final Appearances<Vehicle> MODELS = new Appearances<>("superbwarfare", Vehicle::input);

    public Optional<Socket> socket(String name) {
        return MODELS.socket(entity, "vehicle", name);
    }

    public static ToDoubleFunction<Vehicle> input(String key) {
        return switch (key) {
            case "time" -> state -> (state.entity.tickCount + (double) state.partialTick) / SharedConstants.TICKS_PER_SECOND;
            case "yaw" -> state -> state.entity.getYaw(state.partialTick);
            case "pitch" -> state -> state.entity.getPitch(state.partialTick);
            case "roll" -> state -> state.entity.getRoll(state.partialTick);
            case "turret.yaw" -> state -> state.entity.getTurretYaw(state.partialTick);
            case "turret.pitch" -> state -> state.entity.getTurretPitch(state.partialTick);
            case "barrel.yaw" -> state -> state.entity.getBarrelYRot(state.partialTick);
            case "barrel.pitch" -> state -> state.entity.getBarrelXRot(state.partialTick);
            case "gun.yaw" -> state -> state.entity.getGunYRot(state.partialTick);
            case "gun.pitch" -> state -> state.entity.getGunXRot(state.partialTick);
            case "health" -> state -> state.entity.getHealth() / Math.max(1, state.entity.getMaxHealth());
            case "speed" -> state -> state.entity.getDeltaMovement().horizontalDistance();
            case "vertical_speed" -> state -> state.entity.getDeltaMovement().y;
            case "occupied" -> state -> state.entity.getPassengers().isEmpty() ? 0 : 1;
            case "driver" -> state -> state.entity.getControllingPassenger() == null ? 0 : 1;
            case "passengers" -> state -> state.entity.getPassengers().size();
            case "grounded" -> state -> state.entity.onGround() ? 1 : 0;
            default -> null;
        };
    }

    private static Matrix4f rotation(VehicleEntity vehicle, float partialTick) {
        return new Matrix4f().rotationYXZ((float) Math.toRadians(-vehicle.getYaw(partialTick)),
                (float) Math.toRadians(vehicle.getPitch(partialTick)), (float) Math.toRadians(vehicle.getRoll(partialTick)));
    }

    public static boolean locate(Entity entity, String view, String socket, float partialTick, Matrix4d world) {
        if (!(entity instanceof VehicleEntity vehicle)) return false;
        var id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
        if (!MODELS.contains(id, view)) return false;
        var space = WorldSpace.at(entity.level(), entity.getPosition(partialTick), rotation(vehicle, partialTick));
        var layer = MODELS.prepare(id, view, entity, new Vehicle(vehicle, partialTick), space).orElse(null);
        return layer != null && layer.locate(socket, world);
    }

    public static boolean render(Entity entity, float partialTick, RenderContext context) {
        if (!(entity instanceof VehicleEntity vehicle)) return false;
        var id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
        if (!MODELS.contains(id, "vehicle")) return false;
        return MODELS.renderWorld(id, "vehicle", entity, new Vehicle(vehicle, partialTick), context,
                entity.level(), entity.getPosition(partialTick), rotation(vehicle, partialTick)) == Appearances.Result.REPLACED;
    }
}
