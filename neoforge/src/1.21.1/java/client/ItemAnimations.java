package github.micheanl.mcgltf.neoforge.client;

import github.micheanl.mcgltf.Bootstrap;
import github.micheanl.mcgltf.Scene;
import github.micheanl.mcgltf.neoforge.compat.Guns;
import github.micheanl.mcgltf.neoforge.compat.Kinetics;
import github.micheanl.mcgltf.neoforge.compat.Vehicle;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

@EventBusSubscriber(modid = Bootstrap.NAMESPACE, value = Dist.CLIENT)
public final class ItemAnimations {
    private ItemAnimations() {}

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        var mods = ModList.get();
        if (mods.isLoaded("tacz")) event.enqueueWork(Guns::listen);
        if (mods.isLoaded("create")) event.enqueueWork(Kinetics::listen);
        if (mods.isLoaded("superbwarfare")) {
            event.enqueueWork(() -> Scene.provide("superbwarfare", Vehicle::locate));
        }
    }
}
