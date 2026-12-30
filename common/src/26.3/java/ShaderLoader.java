package github.micheanl.mcgltf;

import dev.spacebod.aetherium.shaders.engine.ShaderPackEngine;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.irisshaders.iris.api.v0.IrisApi;

final class ShaderLoader {
    private ShaderLoader() {}

    static BooleanSupplier status(Predicate<String> loaded) {
        if (loaded.test("iris")) {
            return () -> IrisApi.getInstance().isShaderPackInUse();
        }
        return loaded.test("aetherium") ? () -> ShaderPackEngine.get().running() : () -> false;
    }
}
