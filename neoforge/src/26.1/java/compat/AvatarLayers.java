package github.micheanl.mcgltf.neoforge.compat;

import com.mojang.blaze3d.vertex.PoseStack;
import github.micheanl.mcgltf.compat.Avatars;
import java.util.function.Consumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.jetbrains.annotations.NotNull;

public final class AvatarLayers extends SubmitNodeStorage {
    private static final ThreadLocal<AvatarLayers> LAYERS = ThreadLocal.withInitial(AvatarLayers::new);

    private Avatars.Submission current;

    private AvatarLayers() {}

    public static void submit(Avatars.Submission replacement, Consumer<SubmitNodeCollector> submit) {
        var layers = LAYERS.get();
        var previous = layers.current;
        layers.current = replacement;
        try {
            submit.accept(layers);
        } finally {
            layers.current = previous;
        }
    }

    @Override
    public void submitCustomGeometry(@NotNull PoseStack poses, @NotNull RenderType type,
                                     @NotNull CustomGeometryRenderer geometry) {
        current.submit();
    }
}
