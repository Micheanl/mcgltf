package github.micheanl.mcgltf.mixin;

import net.minecraft.client.renderer.RenderStateShard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(RenderStateShard.class)
public interface LayerState {
    @Mutable
    @Accessor("setupState")
    void setLayerSetup(Runnable setup);

    @Mutable
    @Accessor("clearState")
    void setLayerClear(Runnable clear);
}
