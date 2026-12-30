package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTextureView;
import github.micheanl.mcgltf.resources.Identifiers;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

final class PoseTextures {
    private final RenderType source;
    private final ResourceLocation geometry;
    private final ResourceLocation pose;
    private GpuTextureView previousMesh;
    private GpuTextureView previousPose;

    PoseTextures(RenderType source, String geometry, String pose) {
        this.source = source;
        this.geometry = Identifiers.create(geometry);
        this.pose = Identifiers.create(pose);
    }

    void setup() {
        source.setupRenderState();
        var manager = Minecraft.getInstance().getTextureManager();
        previousMesh = RenderSystem.getShaderTexture(3);
        previousPose = RenderSystem.getShaderTexture(4);
        RenderSystem.setShaderTexture(3, manager.getTexture(geometry).getTextureView());
        RenderSystem.setShaderTexture(4, manager.getTexture(pose).getTextureView());
    }

    void clear() {
        RenderSystem.setShaderTexture(3, previousMesh);
        RenderSystem.setShaderTexture(4, previousPose);
        previousMesh = null;
        previousPose = null;
        source.clearRenderState();
    }
}
