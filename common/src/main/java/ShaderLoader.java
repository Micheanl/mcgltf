package github.micheanl.mcgltf;

import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.irisshaders.iris.api.v0.IrisApi;

final class ShaderLoader {
    private ShaderLoader() {}

    static BooleanSupplier status(Predicate<String> loaded) {
        return loaded.test("iris") ? () -> IrisApi.getInstance().isShaderPackInUse() : () -> false;
    }
}
