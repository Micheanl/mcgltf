package github.micheanl.mcgltf;

import github.micheanl.mcgltf.resources.Identifiers;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;

public record RenderLayers(RenderType solid, RenderType doubleSided, RenderType translucent, RenderType emissive, RenderType additive) {
    public static RenderLayers create(String path) {
        var id = Identifiers.parse(LayerTextures.location(path));
        return new RenderLayers(RenderTypes.entityCutout(id), RenderTypes.entityCutoutNoCull(id),
                RenderTypes.entityTranslucent(id), RenderTypes.entityTranslucentEmissive(id), RenderTypes.energySwirl(id, 0, 0));
    }
}
