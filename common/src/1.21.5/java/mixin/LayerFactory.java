package github.micheanl.mcgltf.mixin;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "net.minecraft.client.renderer.RenderType$CompositeRenderType")
public interface LayerFactory {
    @Accessor("renderPipeline")
    RenderPipeline getPipeline();

    @Mutable
    @Accessor("renderPipeline")
    void setPipeline(RenderPipeline pipeline);
}
