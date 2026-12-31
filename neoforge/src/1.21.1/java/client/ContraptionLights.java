package github.micheanl.mcgltf.neoforge.client;

import github.micheanl.mcgltf.Bootstrap;
import github.micheanl.mcgltf.LambLights.ColoredSource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;
import xyz.atmerek.contraptionlights.api.ContraptionLightsApi;

@EventBusSubscriber(modid = Bootstrap.NAMESPACE, value = Dist.CLIENT)
public final class ContraptionLights {
    private ContraptionLights() {}

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        var mods = ModList.get();
        if (!mods.isLoaded("lambdynlights")) return;
        mods.getModContainerById("contraptionlights").ifPresent(mod -> {
            if (mod.getModInfo().getVersion().compareTo(new DefaultArtifactVersion("1.6.3")) >= 0) {
                event.enqueueWork(Registration::install);
            }
        });
    }

    private static final class Registration {
        static void install() {
            ContraptionLightsApi.registerBehaviorLightColor(ColoredSource.class, ColoredSource::color);
        }
    }
}
