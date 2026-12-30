package github.micheanl.mcgltf.fabric;

import github.micheanl.mcgltf.Bootstrap;
import net.fabricmc.api.ModInitializer;

public final class Main implements ModInitializer {
    @Override
    public void onInitialize() {
        Bootstrap.initialize();
    }
}
