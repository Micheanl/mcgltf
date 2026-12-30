package github.micheanl.mcgltf;

import github.micheanl.mcgltf.resources.Identifiers;
import net.minecraft.client.renderer.RenderType;

record RenderLayers(RenderType solid, RenderType doubleSided, RenderType translucent, RenderType emissive, RenderType additive) {
    static RenderLayers create(String path) {
        var id = Identifiers.create(path);
        return new RenderLayers(RenderType.entityCutout(id), RenderType.entityCutoutNoCull(id),
                RenderType.entityTranslucent(id), RenderType.entityTranslucentEmissive(id), RenderType.energySwirl(id, 0, 0));
    }
}
