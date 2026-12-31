package github.micheanl.mcgltf.compat;

import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.interfaces.data.IDhApiTerrainDataCache;
import com.seibel.distanthorizons.api.interfaces.data.IDhApiTerrainDataRepo;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.objects.data.DhApiTerrainDataPoint;
import github.micheanl.mcgltf.WorldLighting;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.minecraft.core.BlockPos;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;

public final class DistantHorizons {
    private static final DhApiTerrainDataPoint[] MISSING = {};

    private DistantHorizons() {}

    public static CompletableFuture<Optional<WorldLighting>> capture(IDhApiLevelWrapper level, BlockPos from,
            BlockPos to, Matrix4dc modelToWorld, int maxSamples, int fallbackLight) {
        return capture(level, from, to, modelToWorld, maxSamples, fallbackLight, Thread::startVirtualThread);
    }

    public static CompletableFuture<Optional<WorldLighting>> capture(IDhApiLevelWrapper level, BlockPos from,
            BlockPos to, Matrix4dc modelToWorld, int maxSamples, int fallbackLight, Executor worker) {
        var terrain = DhApi.Delayed.terrainRepo;
        if (terrain == null) return CompletableFuture.completedFuture(Optional.empty());
        var start = from.immutable();
        var end = to.immutable();
        var transform = new Matrix4d(modelToWorld);
        return CompletableFuture.supplyAsync(() -> {
            try (var cache = new TerrainCache(terrain)) {
                var samples = new Samples(terrain, level, cache.data(), fallbackLight);
                var grid = WorldLighting.capture(start, end, transform, maxSamples, samples::sample);
                return samples.available ? Optional.of(grid) : Optional.empty();
            }
        }, worker);
    }

    private static final class Samples {
        private final IDhApiTerrainDataRepo terrain;
        private final IDhApiLevelWrapper level;
        private final IDhApiTerrainDataCache cache;
        private final int fallback;
        private final Int2ObjectOpenHashMap<DhApiTerrainDataPoint[]> row = new Int2ObjectOpenHashMap<>();
        private int z;
        private boolean available;

        Samples(IDhApiTerrainDataRepo terrain, IDhApiLevelWrapper level, IDhApiTerrainDataCache cache, int fallback) {
            this.terrain = terrain;
            this.level = level;
            this.cache = cache;
            this.fallback = fallback;
        }

        int sample(BlockPos pos) {
            if (z != pos.getZ()) {
                row.clear();
                z = pos.getZ();
            }
            int x = pos.getX();
            var column = row.get(x);
            if (column == null) {
                var result = terrain.getColumnDataAtBlockPos(level, x, z, cache);
                column = result.success && result.payload != null ? result.payload : MISSING;
                row.put(x, column);
            }
            int y = pos.getY();
            for (var point : column) {
                if (point != null && y >= point.bottomYBlockPos && y < point.topYBlockPos) {
                    available = true;
                    return WorldLighting.pack(point.blockLightLevel, point.skyLightLevel);
                }
            }
            return fallback;
        }
    }
}
