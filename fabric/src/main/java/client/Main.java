package github.micheanl.mcgltf.fabric.client;

import github.micheanl.mcgltf.ShaderPacks;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;

public final class Main implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ShaderPacks.initialize(FabricLoader.getInstance()::isModLoaded);
    }
}
