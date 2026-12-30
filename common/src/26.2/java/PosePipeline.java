package github.micheanl.mcgltf;

import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import github.micheanl.mcgltf.resources.Identifiers;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.renderer.ShaderDefines;

final class PosePipeline extends RenderPipeline {
    private static final Map<RenderPipeline, PosePipeline> PIPELINES = new ConcurrentHashMap<>();

    static RenderPipeline from(RenderPipeline parent) {
        return PIPELINES.computeIfAbsent(parent, PosePipeline::new);
    }

    private static final BindGroupLayout ENTRIES = BindGroupLayout.builder()
            .withSampler("Sampler3").withSampler("Sampler4").build();

    private PosePipeline(RenderPipeline parent) {
        super(Identifiers.create("pose/" + parent.getLocation().getPath()), Identifiers.create("core/deform"),
                parent.getFragmentShader(), parent.getShaderDefines().withOverrides(
                        ShaderDefines.builder().define("FLOAT_TEXELS").build()),
                bindings(parent), parent.getColorTargetStates(), parent.getDepthStencilState(), parent.getPolygonMode(),
                parent.isCull(), parent.getVertexFormatBindings(), parent.getPrimitiveTopology(), parent.getSortKey());
    }

    private static ArrayList<BindGroupLayout> bindings(RenderPipeline parent) {
        var layouts = new ArrayList<>(parent.getBindGroupLayouts());
        layouts.add(ENTRIES);
        return layouts;
    }
}
