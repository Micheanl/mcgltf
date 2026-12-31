package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import github.micheanl.mcgltf.resources.Identifiers;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

final class PosePipeline extends RenderPipeline {
    private record Key(RenderPipeline parent, MaterialProgram program) {}
    private static final Map<Key, PosePipeline> PIPELINES = new ConcurrentHashMap<>();

    static int textureLimit() {
        return RenderSystem.getDevice().getDeviceInfo().limits().maxTextureSizeForFormat(ShaderLayout.FORMAT);
    }

    static RenderPipeline from(RenderPipeline parent, MaterialProgram program) {
        return PIPELINES.computeIfAbsent(new Key(parent, program), key -> new PosePipeline(key.parent(), key.program()));
    }

    private PosePipeline(RenderPipeline parent, MaterialProgram program) {
        super(Identifiers.create(program.path() + "/" + parent.getLocation().getPath()), ShaderLayout.shaders(parent.getShaders(), program),
                parent.getShaderDefines().withOverrides(ShaderLayout.DEFINES),
                ShaderLayout.bindings(parent.getBindGroupLayouts(), program), parent.getColorTargetStates().toArray(ColorTargetState[]::new),
                parent.getDepthStencilState(), parent.getPolygonMode(), parent.isCull(),
                parent.getVertexFormatBindings().toArray(VertexFormat[]::new), parent.getPrimitiveTopology(),
                parent.pushConstantSize(), parent.getSortKey());
    }
}
