package github.micheanl.mcgltf;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeStorage;

final class MaterialLayers {
    private MaterialLayers() {}

    static void submit(List<ModelRenderer.Draw> draws) {
        var storage = new SubmitNodeStorage();
        var context = new RenderContext(new PoseStack(), storage, 0, 0);
        draws.forEach(context::submit);
        Minecraft.getInstance().gameRenderer.featureRenderDispatcher().renderAllFeatures(storage);
    }
}
