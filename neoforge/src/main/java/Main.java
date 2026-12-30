package github.micheanl.mcgltf.neoforge;

import github.micheanl.mcgltf.Bootstrap;
import net.neoforged.fml.common.Mod;

@Mod(Bootstrap.NAMESPACE)
public final class Main {
    public Main() {
        Bootstrap.initialize();
    }
}
