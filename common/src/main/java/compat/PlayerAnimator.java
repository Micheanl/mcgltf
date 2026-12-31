package github.micheanl.mcgltf.compat;

import dev.kosmx.playerAnim.api.layered.IAnimation;
import github.micheanl.mcgltf.Attachment.Anchor;
import java.util.function.DoubleSupplier;
import net.minecraft.client.model.geom.PartPose;

public final class PlayerAnimator {
    private PlayerAnimator() {}

    public static Anchor bone(IAnimation animation, String name, PartPose rest, DoubleSupplier partialTick) {
        return new PlayerPose(animation, rest, partialTick,
                (type, tick, initial) -> animation.get3DTransform(name, type, tick, initial));
    }
}
