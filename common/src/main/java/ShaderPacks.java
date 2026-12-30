package github.micheanl.mcgltf;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

public final class ShaderPacks {
    private static volatile BooleanSupplier status = () -> false;

    private ShaderPacks() {}

    public static void initialize(Predicate<String> loaded) {
        status = ShaderLoader.status(loaded);
    }

    public static void register(BooleanSupplier enabled) {
        status = Objects.requireNonNull(enabled);
    }

    public static boolean active() {
        return status.getAsBoolean();
    }
}
