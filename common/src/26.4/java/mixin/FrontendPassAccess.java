package github.micheanl.mcgltf.mixin;

import com.mojang.renderpearl.backend.api.RenderPassBackend;
import com.mojang.renderpearl.frontend.FrontendRenderPass;
import java.util.Collection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Pseudo
@Mixin(value = FrontendRenderPass.class, remap = false)
public interface FrontendPassAccess {
    @Accessor("backend")
    RenderPassBackend mcgltf$backend();

    @Invoker("validateDraw")
    void mcgltf$validateDraw(Collection<String> textures, boolean indexed, boolean indirect);
}
