package github.micheanl.mcgltf;

import java.util.List;
import net.minecraft.client.Minecraft;

final class MaterialLayers {
    private MaterialLayers() {}

    static void submit(List<ModelRenderer.Draw> draws) {
        var buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        for (var draw : draws) {
            var pose = draw.pose();
            var type = pose.layer().type();
            draw.emit(pose.origin().last(), buffers.getBuffer(type));
            buffers.endBatch(type);
        }
    }
}
