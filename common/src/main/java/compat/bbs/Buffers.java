package github.micheanl.mcgltf.compat.bbs;

import mchorse.bbs_mod.forms.FormUtilsClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;

final class Buffers {
    private Buffers() {}

    static MultiBufferSource.BufferSource source() {
        MultiBufferSource buffers = FormUtilsClient.getProvider();
        return buffers instanceof MultiBufferSource.BufferSource source
                ? source : Minecraft.getInstance().renderBuffers().bufferSource();
    }
}
