package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.spacebod.aetherium.shaders.engine.ShaderPackEngine;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.pathways.HandRenderer;

final class ShaderLoader {
    private static boolean aetherium;

    private ShaderLoader() {}

    static boolean handActive() {
        return HandRenderer.getInstance().isActive();
    }

    static BooleanSupplier status(Predicate<String> loaded) {
        boolean iris = loaded.test("iris");
        aetherium = loaded.test("aetherium");
        if (aetherium) WorldMaterials.shadowSource(ShadowCasters::open);
        return () -> iris && IrisApi.getInstance().isShaderPackInUse() || aetherium && ShaderPackEngine.get().running();
    }

    static void composite(Runnable action) {
        if (!aetherium || !ShaderPackEngine.get().worldActive()) {
            action.run();
            return;
        }
        var projection = RenderSystem.getProjectionMatrixBuffer();
        var type = RenderSystem.getProjectionType();
        var view = RenderSystem.getModelViewMatrixCopy();
        var fog = RenderSystem.getShaderFog();
        WorldMaterials.defer(() -> {
            var hand = RenderSystem.getProjectionMatrixBuffer();
            var previous = RenderSystem.getProjectionType();
            var previousFog = RenderSystem.getShaderFog();
            var stack = RenderSystem.getModelViewStack();
            stack.pushMatrix();
            try {
                stack.set(view);
                RenderSystem.setProjectionMatrix(projection, type);
                RenderSystem.setShaderFog(fog);
                action.run();
            } finally {
                stack.popMatrix();
                RenderSystem.setProjectionMatrix(hand, previous);
                RenderSystem.setShaderFog(previousFog);
            }
        });
    }
}
