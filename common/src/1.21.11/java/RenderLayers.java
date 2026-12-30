package github.micheanl.mcgltf;

import github.micheanl.mcgltf.resources.Identifiers;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;

record RenderLayers(RenderType solid, RenderType doubleSided, RenderType translucent, RenderType emissive, RenderType additive) {
    static RenderLayers create(String path) {
        var id = Identifiers.create(path);
        return new RenderLayers(RenderTypes.entityCutout(id), RenderTypes.entityCutoutNoCull(id),
                RenderTypes.entityTranslucent(id), RenderTypes.entityTranslucentEmissive(id), RenderTypes.energySwirl(id, 0, 0));
    }
}
