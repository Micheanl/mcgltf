package github.micheanl.mcgltf;

import github.micheanl.mcgltf.resources.Identifiers;
import net.minecraft.client.renderer.RenderType;

record RenderLayers(RenderType solid, RenderType doubleSided, RenderType translucent, RenderType emissive) {
    static RenderLayers create(String path) {
        var id = Identifiers.create(path);
        return new RenderLayers(RenderType.entityCutout(id), RenderType.entityCutoutNoCull(id),
                RenderType.entityTranslucent(id), RenderType.entityTranslucentEmissive(id));
    }

    RenderType select(ModelRenderer.Draw draw) {
        if (draw.emissive()) {
            return emissive;
        }
        if (draw.blended()) {
            return translucent;
        }
        return draw.doubleSided() ? doubleSided : solid;
    }
}
