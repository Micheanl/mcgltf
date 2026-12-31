package github.micheanl.mcgltf.mixin;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import github.micheanl.mcgltf.MaterialProgram;
import github.micheanl.mcgltf.PosePipeline;
import github.micheanl.mcgltf.WorldMaterials;
import github.micheanl.mcgltf.compat.MaterialMipmaps;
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

    @Inject(method = "shutdownShaders", at = @At("HEAD"))
    private void releaseFilters(CallbackInfo info) {
        MaterialMipmaps.release();
        WorldMaterials.release();
    }

    @Inject(method = "reloadShaders", at = @At("RETURN"))
    private void loadDeformation(ResourceProvider resources, CallbackInfo info) throws IOException {
        // The game owns the program and closes it on reload or shutdown.
        for (var program : MaterialProgram.values()) {
            String name = PosePipeline.name(program);
            if (!shaders.containsKey(name)) {
                shaders.put(name, new ShaderInstance(resources, name, DefaultVertexFormat.NEW_ENTITY));
            }
        }
    }
}
