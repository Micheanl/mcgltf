package github.micheanl.mcgltf.compat;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline.CreateInfo;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.renderer.ShaderDefines;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.shaderc.Shaderc;

public final class MeshShaderCompiler {
    private static final Map<String, Entry> PROGRAMS = new ConcurrentHashMap<>();

    private record Entry(String source, ShaderDefines defines) {}

    private MeshShaderCompiler() {}

    public static void register(RenderPipeline pipeline, String source) {
        String name = pipeline.getLocation().toString();
        PROGRAMS.putIfAbsent(name, new Entry(source, pipeline.getShaderDefines()));
    }

    public static boolean handles(CreateInfo info) {
        return PROGRAMS.containsKey(info.name());
    }

    public static ByteBuffer compile(CreateInfo info) {
        var entry = PROGRAMS.get(info.name());
        if (entry == null) throw new IllegalStateException("Unregistered mesh pipeline: " + info.name());
        long compiler = Shaderc.shaderc_compiler_initialize();
        if (compiler == 0L) throw new IllegalStateException("Failed to initialize shaderc compiler");
        long options = Shaderc.shaderc_compile_options_initialize();
        try {
            if (options == 0L) throw new IllegalStateException("Failed to initialize shaderc options");
            Shaderc.shaderc_compile_options_set_target_env(options, Shaderc.shaderc_target_env_vulkan,
                    Shaderc.shaderc_env_version_vulkan_1_2);
            Shaderc.shaderc_compile_options_set_optimization_level(options, Shaderc.shaderc_optimization_level_performance);
            Shaderc.shaderc_compile_options_add_macro_definition(options, "MESH_STAGE", "1");
            for (var flag : entry.defines.flags()) {
                Shaderc.shaderc_compile_options_add_macro_definition(options, flag, "1");
            }
            for (var kv : entry.defines.values().entrySet()) {
                Shaderc.shaderc_compile_options_add_macro_definition(options, kv.getKey(), kv.getValue());
            }
            for (var uniform : info.uniforms()) {
                Shaderc.shaderc_compile_options_add_macro_definition(options, "BIND_" + uniform.name(),
                        Integer.toString(uniform.binding()));
            }
            long result = Shaderc.shaderc_compile_into_spv(compiler, entry.source, Shaderc.shaderc_mesh_shader,
                    info.name(), "main", options);
            if (result == 0L) throw new IllegalStateException("Null shaderc result for " + info.name());
            try {
                if (Shaderc.shaderc_result_get_compilation_status(result) != Shaderc.shaderc_compilation_status_success) {
                    throw new IllegalStateException(info.name() + ": " + Shaderc.shaderc_result_get_error_message(result));
                }
                var bytes = Shaderc.shaderc_result_get_bytes(result);
                if (bytes == null) throw new IllegalStateException("Empty SPIR-V for " + info.name());
                return MemoryStack.stackGet().malloc(bytes.remaining()).put(bytes).flip();
            } finally {
                Shaderc.shaderc_result_release(result);
            }
        } finally {
            if (options != 0L) Shaderc.shaderc_compile_options_release(options);
            Shaderc.shaderc_compiler_release(compiler);
        }
    }
}
