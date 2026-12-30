package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import github.micheanl.mcgltf.resources.Identifiers;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

record DeformedLayer(RenderType type) {
    static DeformedLayer create(String color, String geometry, String pose, boolean cull) {
        var layers = RenderLayers.create(color);
        var source = cull ? layers.solid() : layers.doubleSided();
        var binding = new Inputs(source, Identifiers.create(geometry), Identifiers.create(pose));
        var layer = new RenderType("deformed_entity", source.format(), source.mode(), source.bufferSize(),
                source.affectsCrumbling(), source.sortOnUpload(), binding::setup, binding::clear) {};
        return new DeformedLayer(layer);
    }

    private static final class Inputs {
        private final RenderType source;
        private final ResourceLocation geometry;
        private final ResourceLocation pose;
        private int previousGeometry;
        private int previousPose;

        Inputs(RenderType source, ResourceLocation geometry, ResourceLocation pose) {
            this.source = source;
            this.geometry = geometry;
            this.pose = pose;
        }

        void setup() {
            source.setupRenderState();
            previousGeometry = RenderSystem.getShaderTexture(3);
            previousPose = RenderSystem.getShaderTexture(4);
            PosePipeline.use();
            RenderSystem.setShaderTexture(3, geometry);
            RenderSystem.setShaderTexture(4, pose);
        }

        void clear() {
            RenderSystem.setShaderTexture(3, previousGeometry);
            RenderSystem.setShaderTexture(4, previousPose);
            source.clearRenderState();
        }
    }
}
