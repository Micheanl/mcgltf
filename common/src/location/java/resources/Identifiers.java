package github.micheanl.mcgltf.resources;

import github.micheanl.mcgltf.Bootstrap;
import net.minecraft.resources.ResourceLocation;

public final class Identifiers {
    private Identifiers() {}

    public static ResourceLocation parse(String name) {
        return ResourceLocation.parse(name);
    }

    public static ResourceLocation create(String path) {
        return ResourceLocation.fromNamespaceAndPath(Bootstrap.NAMESPACE, path);
    }
}
