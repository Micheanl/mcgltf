package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.pathways.HandRenderer;
import org.joml.Matrix4f;

final class ShaderLoader {
    private ShaderLoader() {}

    static boolean handActive() {
        return HandRenderer.INSTANCE.isActive();
    }

    static BooleanSupplier status(Predicate<String> loaded) {
        return loaded.test("iris") ? () -> IrisApi.getInstance().isShaderPackInUse() : () -> false;
    }

    private static Runnable restoreState() {
        var projection = new Matrix4f(RenderSystem.getProjectionMatrix());
        var type = RenderSystem.getProjectionType();
        var view = new Matrix4f(RenderSystem.getModelViewStack());
        var fog = RenderSystem.getShaderFog();
        return () -> {
            RenderSystem.setProjectionMatrix(projection, type);
            RenderSystem.getModelViewStack().set(view);
            RenderSystem.setShaderFog(fog);
        };
    }

    static void composite(Runnable action) {
        var restoreWorld = restoreState();
        WorldMaterials.defer(() -> {
            var restorePrevious = restoreState();
            try {
                restoreWorld.run();
                action.run();
            } finally {
                restorePrevious.run();
            }
        });
    }
}
