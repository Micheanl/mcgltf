package github.micheanl.mcgltf;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTextureView;
import github.micheanl.mcgltf.resources.Identifiers;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.renderer.texture.AbstractTexture;

final class PosePipeline extends RenderPipeline {
    private record Key(RenderPipeline parent, MaterialProgram program) {}
    private static final Map<Key, PosePipeline> PIPELINES = new ConcurrentHashMap<>();

    static GpuTextureView[] slots(int count) {
        return new GpuTextureView[count];
    }

    static GpuTextureView texture(AbstractTexture image) {
        return image.getTextureView();
    }

    static GpuTextureView scene(RenderTarget target, boolean depth) {
        return depth ? target.getDepthTextureView() : target.getColorTextureView();
    }

    static int textureLimit() {
        return RenderSystem.getDevice().getMaxTextureSize();
    }

    static RenderPipeline from(RenderPipeline parent, MaterialProgram program) {
        return PIPELINES.computeIfAbsent(new Key(parent, program), key -> new PosePipeline(key.parent(), key.program()));
    }

    private PosePipeline(RenderPipeline parent, MaterialProgram program) {
        super(Identifiers.create(program.path() + "/" + parent.getLocation().getPath()), Identifiers.create(program.vertex()),
                Identifiers.create(program.shader()), parent.getShaderDefines(), LayerTextures.extend(parent.getSamplers(), program), parent.getUniforms(),
                parent.getBlendFunction(), parent.getDepthTestFunction(), parent.getPolygonMode(), parent.isCull(),
                parent.isWriteColor(), parent.isWriteAlpha(), parent.isWriteDepth(), parent.getColorLogic(),
                parent.getVertexFormat(), parent.getVertexFormatMode(), parent.getDepthBiasScaleFactor(),
                parent.getDepthBiasConstant(), parent.getSortKey());
    }
}
