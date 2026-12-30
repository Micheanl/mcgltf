package github.micheanl.mcgltf;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import github.micheanl.mcgltf.resources.Identifiers;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

final class PosePipeline extends RenderPipeline {
    private static final Map<RenderPipeline, PosePipeline> PIPELINES = new ConcurrentHashMap<>();

    static RenderPipeline from(RenderPipeline parent) {
        return PIPELINES.computeIfAbsent(parent, PosePipeline::new);
    }

    private PosePipeline(RenderPipeline parent) {
        super(Identifiers.create("pose/" + parent.getLocation().getPath()), Identifiers.create("core/deform"),
                parent.getFragmentShader(), parent.getShaderDefines(), samplers(parent), parent.getUniforms(),
                parent.getBlendFunction(), parent.getDepthTestFunction(), parent.getPolygonMode(), parent.isCull(),
                parent.isWriteColor(), parent.isWriteAlpha(), parent.isWriteDepth(), parent.getColorLogic(),
                parent.getVertexFormat(), parent.getVertexFormatMode(), parent.getDepthBiasScaleFactor(),
                parent.getDepthBiasConstant(), parent.getSortKey());
    }

    private static ArrayList<String> samplers(RenderPipeline parent) {
        var inputs = new ArrayList<>(parent.getSamplers());
        inputs.add("Sampler3");
        inputs.add("Sampler4");
        return inputs;
    }
}
