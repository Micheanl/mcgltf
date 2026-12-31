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

    // The 1.21.1 composite runs at RETURN, after the world matrix and fog have been reset.
    private static Runnable restoreState() {
        var projection = new Matrix4f(RenderSystem.getProjectionMatrix());
        var sorting = RenderSystem.getVertexSorting();
        var view = new Matrix4f(RenderSystem.getModelViewStack());
        var color = RenderSystem.getShaderFogColor().clone();
        var start = RenderSystem.getShaderFogStart();
        var end = RenderSystem.getShaderFogEnd();
        var shape = RenderSystem.getShaderFogShape();
        return () -> {
            RenderSystem.setProjectionMatrix(projection, sorting);
            RenderSystem.getModelViewStack().set(view);
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setShaderFogColor(color[0], color[1], color[2], color[3]);
            RenderSystem.setShaderFogStart(start);
            RenderSystem.setShaderFogEnd(end);
            RenderSystem.setShaderFogShape(shape);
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
