package github.micheanl.mcgltf;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;

public final class PosePipeline {
    public static final String NAME = "mcgltf/deform";

    public static String name(MaterialProgram program) {
        return Bootstrap.NAMESPACE + "/" + program.path();
    }

    private PosePipeline() {}

    static int[] slots(int count) {
        return new int[count];
    }

    static int scene(RenderTarget target, boolean depth) {
        return depth ? target.getDepthTextureId() : target.getColorTextureId();
    }

    static int textureLimit() {
        return RenderSystem.maxSupportedTextureSize();
    }

    static int texture(AbstractTexture image) {
        return image.getId();
    }

    static void use(MaterialProgram program) {
        RenderSystem.setShader(() -> Minecraft.getInstance().gameRenderer.getShader(name(program)));
    }
}
