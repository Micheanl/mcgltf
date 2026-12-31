package github.micheanl.mcgltf.compat;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.Objects;
import java.util.function.Supplier;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.jetbrains.annotations.NotNull;

public final class BufferedLayers extends SubmitNodeStorage {
    private final Supplier<MultiBufferSource> buffers;

    public BufferedLayers(Supplier<MultiBufferSource> buffers) {
        this.buffers = Objects.requireNonNull(buffers);
    }

    @Override
    public void submitCustomGeometry(@NotNull PoseStack poses, @NotNull RenderType type,
                                     @NotNull CustomGeometryRenderer geometry) {
        geometry.render(poses.last(), buffers.get().getBuffer(type));
    }
}
