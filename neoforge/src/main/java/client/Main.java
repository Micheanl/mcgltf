package github.micheanl.mcgltf.neoforge.client;

import github.micheanl.mcgltf.Bootstrap;
import github.micheanl.mcgltf.ShaderPacks;
import github.micheanl.mcgltf.TextureResources;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = Bootstrap.NAMESPACE, dist = Dist.CLIENT)
public final class Main {
    public Main() {
        ShaderPacks.initialize(ModList.get()::isLoaded);
        NeoForge.EVENT_BUS.addListener(RenderFrameEvent.Pre.class, event -> TextureResources.beginFrame());
    }
}
