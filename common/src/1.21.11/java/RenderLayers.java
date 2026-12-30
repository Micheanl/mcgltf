package github.micheanl.mcgltf;

import github.micheanl.mcgltf.resources.Identifiers;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;

record RenderLayers(RenderType solid, RenderType doubleSided, RenderType translucent, RenderType emissive) {
    static RenderLayers create(String path) {
        var id = Identifiers.create(path);
        return new RenderLayers(RenderTypes.entityCutout(id), RenderTypes.entityCutoutNoCull(id),
                RenderTypes.entityTranslucent(id), RenderTypes.entityTranslucentEmissive(id));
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
