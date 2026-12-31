package github.micheanl.mcgltf.neoforge.compat;

import github.micheanl.mcgltf.RenderContext;
import mcinterface1211.InterfaceRender;
import minecrafttransportsimulator.baseclasses.TransformationMatrix;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Matrix4f;

final class VehicleView {
    private VehicleView() {}

    static RenderContext context(int light) {
        if (InterfaceRender.matrixStack == null || InterfaceRender.renderBuffer == null) return null;
        return new RenderContext(InterfaceRender.matrixStack, InterfaceRender.renderBuffer, light, OverlayTexture.NO_OVERLAY);
    }

    static Matrix4f local(TransformationMatrix transform) {
        return InterfaceRender.convertMatrix4f(transform);
    }
}
