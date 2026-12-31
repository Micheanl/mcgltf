package github.micheanl.mcgltf.compat;

import github.micheanl.mcgltf.Appearances;
import github.micheanl.mcgltf.Pose;
import github.micheanl.mcgltf.RenderContext;
import github.micheanl.mcgltf.Socket;
import github.micheanl.mcgltf.WorldSpace;
import io.github.foundationgames.automobility.automobile.render.AutomobileModels;
import io.github.foundationgames.automobility.automobile.render.RenderableAutomobile;
import java.util.Optional;
import java.util.function.ToDoubleFunction;
import net.minecraft.SharedConstants;
import net.minecraft.client.model.Model;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3fc;

public record Automobility(float wheelRadians, float steering, float suspension, float rearYawRadians,
                           boolean running, boolean grounded, int boost, int turbo, double seconds) {
    private static final Appearances<Automobility> FRAMES = new Appearances<>("automobility", Automobility::input);

    private static final Appearances<Automobility> PARTS = new Appearances<>("automobility/parts", Automobility::input);

    public static final class Parts {
        private record Part(String view, ResourceLocation id, Model model) {}

        private final RenderableAutomobile vehicle;
        private final float partialTick;
        private final Part[] parts;
        private Automobility pose;
        private Model replaced;

        public Parts(RenderableAutomobile vehicle, float partialTick) {
            this.vehicle = vehicle;
            this.partialTick = partialTick;
            var frame = vehicle.getFrame();
            var engine = vehicle.getEngine();
            var wheels = vehicle.getWheels();
            var front = vehicle.getFrontAttachmentType();
            var rear = vehicle.getRearAttachmentType();
            parts = new Part[] {
                    part("frame", frame.getId(), frame.model().modelId()),
                    part("engine", engine.getId(), engine.model().modelId()),
                    part("wheel", wheels.getId(), wheels.model().modelId()),
                    part("front", front.getId(), front.model().modelId()),
                    part("rear", rear.getId(), rear.model().modelId())
            };
        }

        private static Part part(String name, ResourceLocation id, ResourceLocation model) {
            if (id == null || !PARTS.contains(id.toString(), name)) return null;
            return new Part(name, id, AutomobileModels.getModel(model));
        }

        public Appearances.Layer prepare(Model model) {
            replaced = null;
            for (var part : parts) {
                if (part == null || part.model != model) continue;
                if (pose == null) pose = sample(vehicle, partialTick);
                var layer = PARTS.prepare(part.id.toString(), part.view, vehicle, pose).orElse(null);
                if (layer != null && layer.result() == Appearances.Result.REPLACED) replaced = model;
                return layer;
            }
            return null;
        }

        public boolean original(Model model) { return replaced != model; }
    }

    private static Matrix4f rotation(RenderableAutomobile vehicle, float partialTick) {
        return new Matrix4f().rotationY((float) Math.toRadians(-vehicle.getAutomobileYaw(partialTick)));
    }

    public static boolean locate(Entity entity, RenderableAutomobile vehicle, String view, String socket,
                                 float partialTick, Matrix4d world) {
        var id = vehicle.getFrame().getId().toString();
        if (!FRAMES.contains(id, view)) return false;
        var space = WorldSpace.at(entity.level(), entity.getPosition(partialTick), rotation(vehicle, partialTick));
        var layer = FRAMES.prepare(id, view, entity, sample(vehicle, partialTick), space).orElse(null);
        return layer != null && layer.locate(socket, world);
    }

    public static Appearances.Result render(RenderableAutomobile vehicle, float partialTick, RenderContext context) {
        var id = vehicle.getFrame().getId().toString();
        String view = vehicle.debris() ? "debris" : "vehicle";
        if (!FRAMES.contains(id, view)) return Appearances.Result.ABSENT;
        var state = sample(vehicle, partialTick);
        var yaw = rotation(vehicle, partialTick);
        if (vehicle instanceof Entity entity) {
            return FRAMES.renderWorld(id, view, entity, state, context, entity.level(), entity.getPosition(partialTick), yaw);
        }
        return FRAMES.render(id, view, vehicle, state, context, (value, instance, render) -> render.poses().mulPose(yaw));
    }

    public static Optional<Socket> socket(RenderableAutomobile vehicle, String name) {
        return FRAMES.socket(vehicle, vehicle.debris() ? "debris" : "vehicle", name);
    }

    public static ToDoubleFunction<Automobility> input(String key) {
        return switch (key) {
            case "time" -> Automobility::seconds;
            case "wheel" -> state -> Math.toDegrees(state.wheelRadians);
            case "steering" -> Automobility::steering;
            case "suspension" -> Automobility::suspension;
            case "rear_yaw" -> state -> Math.toDegrees(state.rearYawRadians);
            case "running" -> state -> state.running ? 1 : 0;
            case "grounded" -> state -> state.grounded ? 1 : 0;
            case "boost" -> Automobility::boost;
            case "turbo" -> Automobility::turbo;
            default -> null;
        };
    }

    public static Automobility sample(RenderableAutomobile vehicle, float partialTick) {
        return new Automobility((float) Math.toRadians(vehicle.getWheelAngle(partialTick)),
                vehicle.getSteering(partialTick), vehicle.getSuspensionBounce(partialTick),
                (float) Math.toRadians(vehicle.getRearAttachmentYaw(partialTick)),
                vehicle.engineRunning(), vehicle.automobileOnGround(), vehicle.getBoostTimer(), vehicle.getTurboCharge(),
                (vehicle.getTime() + (double) partialTick) / SharedConstants.TICKS_PER_SECOND);
    }

    public void wheel(Pose pose, int node, Vector3fc axle, Vector3fc steeringAxis, float maximumTurnRadians) {
        pose.rotate(node, new Quaternionf().rotationAxis(steering * maximumTurnRadians, steeringAxis)
                .rotateAxis(wheelRadians, axle));
    }

    public void chassis(Pose pose, int node, Vector3fc travel) {
        pose.translate(node, travel.x() * suspension, travel.y() * suspension, travel.z() * suspension);
    }
}
