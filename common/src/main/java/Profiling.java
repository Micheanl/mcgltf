package github.micheanl.mcgltf;

import net.minecraft.client.Minecraft;
import net.minecraft.util.profiling.ProfilerFiller;

final class Profiling {
    private Profiling() {}

    static ProfilerFiller current() {
        return Minecraft.getInstance().getProfiler();
    }
}
