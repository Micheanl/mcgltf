package github.micheanl.mcgltf.neoforge.compat;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.kinetics.base.KineticBlockEntityRenderer;
import github.micheanl.mcgltf.Appearances;
import github.micheanl.mcgltf.Batches;
import github.micheanl.mcgltf.Pose;
import github.micheanl.mcgltf.RenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Matrix4f;
import org.joml.Vector3f;

public record Kinetics(Direction.Axis axis, float angle, float speed) {
    private static final Batches BATCHES = new Batches();
    private static final Appearances<Kinetics> MODELS = new Appearances<>("create", key -> switch (key) {
        case "time" -> value -> {
            var level = Minecraft.getInstance().level;
            return level == null ? 0 : level.getGameTime() / (double) net.minecraft.SharedConstants.TICKS_PER_SECOND;
        };
        case "rotation" -> state -> Math.toDegrees(state.angle);
        case "speed" -> Kinetics::speed;
        case "running" -> state -> state.speed == 0 ? 0 : 1;
        default -> null;
    });

    public static void listen() {
        NeoForge.EVENT_BUS.addListener(RenderLevelStageEvent.class, event -> {
            if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
                var level = Minecraft.getInstance().level;
                if (level != null) BATCHES.begin(level);
            } else if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES && BATCHES.collecting()) {
                BATCHES.flush();
            }
        });
        NeoForge.EVENT_BUS.addListener(ClientPlayerNetworkEvent.LoggingOut.class, event -> BATCHES.close());
    }

    public static Kinetics sample(KineticBlockEntity block) {
        var axis = KineticBlockEntityRenderer.getRotationAxisOf(block);
        float angle = KineticBlockEntityRenderer.getAngleForBe(block, block.getBlockPos(), axis);
        return new Kinetics(axis, angle, block.getSpeed());
    }

    public void rotate(Pose pose, int node) {
        var direction = Direction.fromAxisAndDirection(axis, Direction.AxisDirection.POSITIVE);
        pose.rotate(node, new Vector3f(direction.getStepX(), direction.getStepY(), direction.getStepZ()), angle);
    }

    public static Appearances.Result render(KineticBlockEntity block, RenderContext context) {
        var id = BuiltInRegistries.BLOCK.getKey(block.getBlockState().getBlock()).toString();
        var axis = KineticBlockEntityRenderer.getRotationAxisOf(block);
        if (axis == null || !MODELS.contains(id, axis.getName())) return Appearances.Result.ABSENT;
        var batches = context.buffers() == Minecraft.getInstance().renderBuffers().bufferSource() ? BATCHES : null;
        return MODELS.renderWorld(id, axis.getName(), block, sample(block), context, block.getLevel(),
                Vec3.atLowerCornerOf(block.getBlockPos()), new Matrix4f().translation(0.5f, 0.5f, 0.5f), batches);
    }
}
