package github.micheanl.mcgltf;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;

final class WorldTarget {
    private WorldTarget() {}

    static RenderTarget current() { return Minecraft.getInstance().gameRenderer.mainRenderTarget(); }

    static boolean readable(RenderTarget source) {
        return source.getColorTexture() != null && source.getDepthTexture() != null;
    }

    static boolean compatible(RenderTarget source, RenderTarget snapshot) {
        return source.getColorTexture().getFormat() == snapshot.getColorTexture().getFormat()
                && source.getDepthTexture().getFormat() == snapshot.getDepthTexture().getFormat();
    }

    static RenderTarget allocate(RenderTarget source) {
        return new TextureTarget("mcgltf scene", source.width, source.height, true, source.getColorTexture().getFormat());
    }

    static void copy(RenderTarget source, RenderTarget target) {
        RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(
                source.getColorTexture(), target.getColorTexture(), 0, 0, 0, 0, 0, source.width, source.height);
        target.copyDepthFrom(source);
    }
}
