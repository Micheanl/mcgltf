package github.micheanl.mcgltf;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.vertices.IrisVertexFormats;

public final class ShaderPacks {
    private static volatile boolean iris;
    private static volatile BooleanSupplier status = () -> false;

    private ShaderPacks() {}

    public static void initialize(Predicate<String> loaded) {
        iris = loaded.test("iris");
        status = ShaderLoader.status(loaded);
    }

    public static void register(BooleanSupplier enabled) {
        status = Objects.requireNonNull(enabled);
    }

    public static boolean isEntityFormat(Object format) {
        return iris && format == IrisVertexFormats.ENTITY;
    }

    static long entityState() {
        var state = CapturedRenderingState.INSTANCE;
        return (state.getCurrentRenderedEntity() & 0xffffL)
                | (state.getCurrentRenderedBlockEntity() & 0xffffL) << 16
                | (state.getCurrentRenderedItem() & 0xffffL) << 32;
    }

    public static boolean active() {
        return status.getAsBoolean();
    }
}
