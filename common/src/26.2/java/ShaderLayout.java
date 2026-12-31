package github.micheanl.mcgltf;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.ShaderDefines;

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
        // In 26.2 the OpenGL ByteBuffer path always reads unsigned bytes, even for RGBA32_FLOAT.
        var device = RenderSystem.getDevice();
        try (var source = device.createBuffer(() -> "glTF texture upload", GpuBuffer.USAGE_COPY_SRC, pixels.duplicate())) {
            copy(source.slice(), target);
        }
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
            builder.withSampler(name);
        }
        return builder.build();
    }

    static List<BindGroupLayout> bindings(List<BindGroupLayout> source, MaterialProgram program) {
        var layouts = new ArrayList<>(source);
        layouts.add(program.physical() ? MATERIALS : INPUTS);
        return layouts;
    }
}
