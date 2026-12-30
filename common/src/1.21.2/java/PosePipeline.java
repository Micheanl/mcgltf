package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import github.micheanl.mcgltf.resources.Identifiers;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.CoreShaders;
import net.minecraft.client.renderer.ShaderProgram;

final class PosePipeline {
    private static final ShaderProgram PARENT = CoreShaders.RENDERTYPE_ENTITY_CUTOUT;
    private static final ShaderProgram PROGRAM = new ShaderProgram(Identifiers.create("core/deform"),
            PARENT.vertexFormat(), PARENT.defines());

    private PosePipeline() {}

    static void use() {
        RenderSystem.setShader(Minecraft.getInstance().getShaderManager().getProgram(PROGRAM));
    }
}
