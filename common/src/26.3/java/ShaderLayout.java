package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import github.micheanl.mcgltf.resources.Identifiers;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.resources.Identifier;

final class ShaderLayout {
    static final int TRANSFER = GpuBuffer.USAGE_MAP_WRITE | GpuBuffer.USAGE_COPY_SRC;
    static final int USAGE = GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING;
    static final GpuFormat FORMAT = GpuFormat.RGBA32_FLOAT;
    static final FilterMode FILTER = FilterMode.NEAREST;
    static final ShaderDefines DEFINES = ShaderDefines.builder().define("FLOAT_TEXELS").build();
    private static final BindGroupLayout INPUTS = layout(MaterialProgram.DEFORM);
    private static final BindGroupLayout MATERIALS = layout(MaterialProgram.LAYERED);

    private ShaderLayout() {}

    static void upload(GpuTexture target, ByteBuffer pixels) {
        RenderSystem.getDevice().createCommandEncoder().writeToTexture(target, pixels.duplicate(),
                0, 0, 0, 0, target.getWidth(0), target.getHeight(0));
    }

    static void copy(GpuBufferSlice source, GpuTexture target) {
        int width = target.getWidth(0);
        int height = target.getHeight(0);
        RenderSystem.getDevice().createCommandEncoder().copyBufferToTexture(
                source, 0, 0, width, height, target, 0, 0, width, height, 0, 0);
    }

    private static BindGroupLayout layout(MaterialProgram program) {
        var builder = BindGroupLayout.builder();
        for (var name : LayerTextures.samplers(program)) {
            builder.withUniform(name, UniformType.COMBINED_IMAGE_SAMPLER);
        }
        return builder.build();
    }

    static List<BindGroupLayout> bindings(List<BindGroupLayout> source, MaterialProgram program) {
        var layouts = new ArrayList<>(source);
        layouts.add(program.physical() ? MATERIALS : INPUTS);
        return layouts;
    }

    static Map<ShaderType, Identifier> shaders(Map<ShaderType, Identifier> source, MaterialProgram material) {
        var shaders = new EnumMap<>(source);
        shaders.put(ShaderType.VERTEX, Identifiers.create(material.vertex()));
        shaders.put(ShaderType.FRAGMENT, Identifiers.create(material.shader()));
        return shaders;
    }
}
