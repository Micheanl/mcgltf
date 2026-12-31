package github.micheanl.mcgltf;

import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.pathways.HandRenderer;

final class ShaderLoader {
    private ShaderLoader() {}

    static boolean handActive() {
        return HandRenderer.INSTANCE.isActive();
    }

    static void composite(Runnable action) {
        action.run();
    }

    static BooleanSupplier status(Predicate<String> loaded) {
        return loaded.test("iris") ? () -> IrisApi.getInstance().isShaderPackInUse() : () -> false;
    }
}
