package github.micheanl.mcgltf;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL30;

final class WorldTarget {
    private WorldTarget() {}

    static RenderTarget current() { return Minecraft.getInstance().getMainRenderTarget(); }

    static boolean readable(RenderTarget source) {
        return source.useDepth && source.frameBufferId >= 0;
    }

    static boolean compatible(RenderTarget source, RenderTarget snapshot) {
        return source.useDepth == snapshot.useDepth;
    }

    static RenderTarget allocate(RenderTarget source) {
        return new TextureTarget(source.width, source.height, true, Minecraft.ON_OSX);
    }

    static void copy(RenderTarget source, RenderTarget target) {
        try {
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, source.frameBufferId);
            GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target.frameBufferId);
            GlStateManager._glBlitFrameBuffer(0, 0, source.width, source.height, 0, 0, target.width, target.height,
                    GL30.GL_COLOR_BUFFER_BIT | GL30.GL_DEPTH_BUFFER_BIT, GL30.GL_NEAREST);
        } finally {
            source.bindWrite(false);
        }
    }
}
