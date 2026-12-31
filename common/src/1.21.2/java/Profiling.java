package github.micheanl.mcgltf;

import net.minecraft.util.profiling.Profiler;
import net.minecraft.util.profiling.ProfilerFiller;

final class Profiling {
    private Profiling() {}

    static ProfilerFiller current() {
        return Profiler.get();
    }
}
