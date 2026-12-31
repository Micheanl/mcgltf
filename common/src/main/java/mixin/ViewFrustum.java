package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.Visibility;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(LevelRenderer.class)
abstract class ViewFrustum implements Visibility {
    @Shadow private Frustum cullingFrustum;

    @Override
    public Frustum viewFrustum() {
        return cullingFrustum;
    }
}
