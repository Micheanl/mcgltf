package github.micheanl.mcgltf;

import com.mojang.renderpearl.api.commands.RenderPass;
import dev.spacebod.aetherium.shaders.engine.EntityPhases;
import dev.spacebod.aetherium.shaders.engine.ShaderPackEngine;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;

public final class ShadowCasters implements WorldMaterials.Casters {
    private static final ScopedValue<FeatureRenderDispatcher.PreparedFrame> ACTIVE = ScopedValue.newInstance();
    private final SubmitNodeStorage geometry = new SubmitNodeStorage();

    private ShadowCasters() {}

    static ShadowCasters open() {
        var engine = ShaderPackEngine.get();
        return engine.worldActive() && engine.shadowsDrawEntities() ? new ShadowCasters() : null;
    }

    @Override
    public void submit(RenderContext context, ModelRenderer.Draw draw) {
        new RenderContext(context.poses(), geometry, context.light(), context.overlay()).submit(draw);
    }

    public static void include(Runnable render) {
        if (!(WorldMaterials.casters() instanceof ShadowCasters casters) || ACTIVE.isBound()) {
            render.run();
            return;
        }
        var dispatcher = ShaderPackEngine.get().handDispatcher();
        try (var frame = dispatcher.prepareFrame(casters.geometry)) {
            if (frame.isEmpty()) render.run();
            else ScopedValue.where(ACTIVE, frame).run(render);
        }
    }

    public static void submit(RenderPass pass) {
        if (!ACTIVE.isBound()) return;
        var frame = ACTIVE.get();
        frame.executeSolid(pass);
        EntityPhases.drawTranslucentEntities(frame, pass);
    }
}
