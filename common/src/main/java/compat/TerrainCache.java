package github.micheanl.mcgltf.compat;

import com.seibel.distanthorizons.api.interfaces.data.IDhApiTerrainDataCache;
import com.seibel.distanthorizons.api.interfaces.data.IDhApiTerrainDataRepo;

record TerrainCache(IDhApiTerrainDataCache data) implements AutoCloseable {
    TerrainCache(IDhApiTerrainDataRepo terrain) {
        this(terrain.createSoftCache());
    }

    @Override
    public void close() {
        data.close();
    }
}
