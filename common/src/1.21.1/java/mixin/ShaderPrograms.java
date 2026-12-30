package github.micheanl.mcgltf.mixin;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import github.micheanl.mcgltf.PosePipeline;
import java.io.IOException;
import java.util.Map;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class ShaderPrograms {
    @Shadow @Final private Map<String, ShaderInstance> shaders;

    @Inject(method = "reloadShaders", at = @At("RETURN"))
    private void loadDeformation(ResourceProvider resources, CallbackInfo info) throws IOException {
        // The game owns the program and closes it on reload or shutdown.
        if (!shaders.containsKey(PosePipeline.NAME)) {
            shaders.put(PosePipeline.NAME, new ShaderInstance(resources, PosePipeline.NAME, DefaultVertexFormat.NEW_ENTITY));
        }
    }
}
