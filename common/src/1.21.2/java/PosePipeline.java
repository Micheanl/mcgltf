package github.micheanl.mcgltf;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import github.micheanl.mcgltf.resources.Identifiers;
import java.util.EnumMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.CoreShaders;
import net.minecraft.client.renderer.ShaderProgram;
import net.minecraft.client.renderer.texture.AbstractTexture;

final class PosePipeline {
    private static final ShaderProgram PARENT = CoreShaders.RENDERTYPE_ENTITY_CUTOUT;
    private static final EnumMap<MaterialProgram, ShaderProgram> PROGRAMS = new EnumMap<>(MaterialProgram.class);

    static {
        for (var program : MaterialProgram.values()) {
            PROGRAMS.put(program, new ShaderProgram(Identifiers.create(program.vertex()), PARENT.vertexFormat(), PARENT.defines()));
        }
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
        RenderSystem.setShader(Minecraft.getInstance().getShaderManager().getProgram(PROGRAMS.get(program)));
    }
}
