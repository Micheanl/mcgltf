package github.micheanl.mcgltf.compat;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.core.util.MathHelper;
import dev.kosmx.playerAnim.core.util.Vec3f;
import github.micheanl.mcgltf.Attachment.Anchor;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleSupplier;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;

final class PlayerPose implements Anchor {
    @FunctionalInterface
    interface Sample {
        Vec3f transform(TransformType type, float tick, Vec3f initial);
    }

    private final IAnimation animation;
    private final DoubleSupplier partialTick;
    private final Sample sample;
    private final ModelPart part = new ModelPart(List.of(), Map.of());
    private final Vec3f position;
    private final Vec3f rotation;
    private final Vec3f scale;

    PlayerPose(IAnimation animation, PartPose rest, DoubleSupplier partialTick, Sample sample) {
        this.animation = animation;
        this.partialTick = partialTick;
        this.sample = sample;
        part.loadPose(rest);
        position = new Vec3f(part.x, part.y, part.z);
        rotation = new Vec3f(MathHelper.clampToRadian(part.xRot), MathHelper.clampToRadian(part.yRot),
                MathHelper.clampToRadian(part.zRot));
        scale = new Vec3f(part.xScale, part.yScale, part.zScale);
    }

    @Override
    public boolean apply(PoseStack poses) {
        var offset = position;
        var angles = rotation;
        var size = scale;
        if (animation.isActive()) {
            float tick = (float) partialTick.getAsDouble();
            offset = sample.transform(TransformType.POSITION, tick, offset);
            angles = sample.transform(TransformType.ROTATION, tick, angles);
            size = sample.transform(TransformType.SCALE, tick, size);
        }
        part.setPos(offset.getX(), offset.getY(), offset.getZ());
        part.setRotation(angles.getX(), angles.getY(), angles.getZ());
        part.xScale = size.getX();
        part.yScale = size.getY();
        part.zScale = size.getZ();
        part.translateAndRotate(poses);
        return true;
    }
}
