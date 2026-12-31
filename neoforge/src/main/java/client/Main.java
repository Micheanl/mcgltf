package github.micheanl.mcgltf.neoforge.client;

import github.micheanl.mcgltf.Bootstrap;
import github.micheanl.mcgltf.Integrations;
import github.micheanl.mcgltf.TextureResources;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;

@Mod(value = Bootstrap.NAMESPACE, dist = Dist.CLIENT)
public final class Main {
    public Main() {
        var mods = ModList.get();
        Integrations.initialize(mods::isLoaded, (id, minimum) -> mods.getModContainerById(id)
                .map(mod -> mod.getModInfo().getVersion().compareTo(new DefaultArtifactVersion(minimum)) >= 0)
                .orElse(false));
        NeoForge.EVENT_BUS.addListener(RenderFrameEvent.Pre.class, event -> TextureResources.beginFrame());
    }
}
