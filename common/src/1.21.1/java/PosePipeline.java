package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;

public final class PosePipeline {
    public static final String NAME = "mcgltf/deform";

    private PosePipeline() {}

    static void use() {
        RenderSystem.setShader(() -> Minecraft.getInstance().gameRenderer.getShader(NAME));
    }
}
