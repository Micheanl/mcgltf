package github.micheanl.mcgltf.neoforge.compat;

import github.micheanl.mcgltf.Appearances;
import github.micheanl.mcgltf.Socket;
import github.micheanl.mcgltf.WorldSpace;
import java.util.Locale;
import java.util.Optional;
import java.util.function.ToDoubleFunction;
import minecrafttransportsimulator.baseclasses.Point3D;
import minecrafttransportsimulator.baseclasses.RotationMatrix;
import minecrafttransportsimulator.baseclasses.TransformationMatrix;
import minecrafttransportsimulator.entities.components.AEntityD_Definable;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;

public record ImmersiveVehicles(AEntityD_Definable<?> entity, float partialTick) {
    private static final Appearances<ImmersiveVehicles> MODELS =
            new Appearances<>("mts", ImmersiveVehicles::variable);

    public static ToDoubleFunction<ImmersiveVehicles> variable(String name) {
        if (name.equals("time")) return state -> (state.entity.ticksExisted + (double) state.partialTick) / SharedConstants.TICKS_PER_SECOND;
        return state -> state.entity.getOrCreateVariable(name).computeValue(state.partialTick);
    }

    private String view() {
        return entity.subDefinition == null ? "" : entity.subDefinition.subName;
    }

    public Optional<Socket> socket(String name) {
        return MODELS.socket(entity, view(), name);
    }

    private String id() {
        var definition = entity.definition;
        return (definition.packID + ":" + definition.systemName).toLowerCase(Locale.ROOT);
    }

    public boolean locate(String name, Matrix4d destination) {
        if (!entity.isValid || entity.definition == null) return false;
        var current = socket(name).orElse(null);
        if (current != null && current.world(destination)) return true;
        var level = Minecraft.getInstance().level;
        String id = id();
        String view = view();
        if (level == null || !MODELS.contains(id, view)) return false;
        var orientation = new RotationMatrix();
        var position = entity.position;
        if (entity.requiresDeltaUpdates()) {
            entity.getInterpolatedOrientation(orientation, partialTick);
            position = new Point3D().set(entity.prevPosition).interpolate(position, partialTick);
        } else {
            orientation.set(entity.orientation);
        }
        var scale = new Point3D().set(entity.prevScale).interpolate(entity.scale, partialTick);
        var transform = new TransformationMatrix().resetTransforms().applyRotation(orientation).applyScaling(scale);
        var origin = new Vec3(position.x, position.y, position.z);
        var space = WorldSpace.at(level, origin, VehicleView.local(transform));
        var layer = MODELS.prepare(id, view, entity, this, space).orElse(null);
        return layer != null && layer.locate(name, destination);
    }

    public Appearances.Result render(TransformationMatrix transform) {
        String id = id();
        String view = view();
        if (!MODELS.contains(id, view)) return Appearances.Result.ABSENT;
        var context = VehicleView.context(entity.getWorldLightValue());
        if (context == null) return Appearances.Result.ABSENT;
        var origin = entity.position;
        return MODELS.renderWorld(id, view, entity, this, context, Minecraft.getInstance().level,
                new Vec3(origin.x, origin.y, origin.z), VehicleView.local(transform));
    }
}
