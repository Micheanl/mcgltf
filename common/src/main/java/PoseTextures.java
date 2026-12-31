package github.micheanl.mcgltf;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import github.micheanl.mcgltf.resources.Identifiers;
import java.util.function.IntConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;

final class PoseTextures {
    private static RenderTarget scene;
    private final Runnable begin;
    private final Runnable end;
    private final IntConsumer bind;
    private final IntConsumer restore;
    private final int count;
    private int bound;

    static void attach(RenderTarget target) { scene = target; }
    static void detach() { scene = null; }

    PoseTextures(LayerTextures inputs, Runnable begin, Runnable end) {
        this.begin = begin;
        this.end = end;
        var paths = inputs.inputs();
        count = paths.size();
        var ids = paths.stream().map(LayerTextures::location).map(Identifiers::parse).toArray(ResourceLocation[]::new);
        var previous = PosePipeline.slots(ids.length);
        var empty = previous[0];
        bind = i -> {
            int unit = LayerTextures.FIRST + i;
            previous[i] = RenderSystem.getShaderTexture(unit);
            bound = i + 1;
            switch (paths.get(i)) {
                case SceneBuffers.COLOR -> RenderSystem.setShaderTexture(unit, PosePipeline.scene(scene, false));
                case SceneBuffers.DEPTH -> RenderSystem.setShaderTexture(unit, PosePipeline.scene(scene, true));
                default -> {
                    var image = Minecraft.getInstance().getTextureManager().getTexture(ids[i]);
                    RenderSystem.setShaderTexture(unit, PosePipeline.texture(image));
                }
            }
        };
        restore = i -> {
            RenderSystem.setShaderTexture(LayerTextures.FIRST + i, previous[i]);
            previous[i] = empty;
        };
    }

    void setup() {
        try {
            begin.run();
            for (int i = 0; i < count; i++) {
                bind.accept(i);
            }
        } catch (RuntimeException | Error e) {
            clear();
            throw e;
        }
    }

    void clear() {
        try {
            while (bound > 0) {
                restore.accept(--bound);
            }
        } finally {
            end.run();
        }
    }
}
