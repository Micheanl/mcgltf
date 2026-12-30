package github.micheanl.mcgltf.resources;

import github.micheanl.mcgltf.Bootstrap;
import net.minecraft.resources.Identifier;

public final class Identifiers {
    private Identifiers() {}

    public static Identifier parse(String name) {
        return Identifier.parse(name);
    }

    public static Identifier create(String path) {
        return Identifier.fromNamespaceAndPath(Bootstrap.NAMESPACE, path);
    }
}
