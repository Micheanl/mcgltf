package github.micheanl.mcgltf.fabric.client;

import github.micheanl.mcgltf.Integrations;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;

public final class Main implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        var loader = FabricLoader.getInstance();
        Integrations.initialize(loader::isModLoaded, (id, minimum) -> {
            var mod = loader.getModContainer(id);
            if (mod.isEmpty()) return false;
            try {
                return mod.get().getMetadata().getVersion().compareTo(Version.parse(minimum)) >= 0;
            } catch (VersionParsingException e) {
                throw new IllegalArgumentException(minimum, e);
            }
        });
    }
}
