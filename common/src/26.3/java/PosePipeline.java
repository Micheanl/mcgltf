package github.micheanl.mcgltf;

import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import github.micheanl.mcgltf.resources.Identifiers;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.resources.Identifier;

final class PosePipeline extends RenderPipeline {
    private static final Map<RenderPipeline, PosePipeline> PIPELINES = new ConcurrentHashMap<>();

    static RenderPipeline from(RenderPipeline parent) {
        return PIPELINES.computeIfAbsent(parent, PosePipeline::new);
    }

    private static final BindGroupLayout ENTRIES = BindGroupLayout.builder()
            .withUniform("Sampler3", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("Sampler4", UniformType.COMBINED_IMAGE_SAMPLER).build();

    private PosePipeline(RenderPipeline parent) {
        super(Identifiers.create("pose/" + parent.getLocation().getPath()), shaders(parent),
                parent.getShaderDefines().withOverrides(ShaderDefines.builder().define("FLOAT_TEXELS").build()),
                bindings(parent), parent.getColorTargetStates().toArray(ColorTargetState[]::new),
                parent.getDepthStencilState(), parent.getPolygonMode(), parent.isCull(),
                parent.getVertexFormatBindings().toArray(VertexFormat[]::new), parent.getPrimitiveTopology(),
                parent.pushConstantSize(), parent.getSortKey());
    }

    private static Map<ShaderType, Identifier> shaders(RenderPipeline parent) {
        var shaders = new EnumMap<>(parent.getShaders());
        shaders.put(ShaderType.VERTEX, Identifiers.create("core/deform"));
        return shaders;
    }

    private static ArrayList<BindGroupLayout> bindings(RenderPipeline parent) {
        var layouts = new ArrayList<>(parent.getBindGroupLayouts());
        layouts.add(ENTRIES);
        return layouts;
    }
}
