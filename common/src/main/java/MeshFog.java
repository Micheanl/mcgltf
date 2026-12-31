package github.micheanl.mcgltf;

import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.systems.RenderSystem;

final class MeshFog {
    private MeshFog() {}

    static void read(float[] params, float[] color) {
        var c = RenderSystem.getShaderFogColor();
        params[0] = RenderSystem.getShaderFogStart();
        params[1] = RenderSystem.getShaderFogEnd();
        params[2] = RenderSystem.getShaderFogShape() == FogShape.CYLINDER ? 1 : 0;
        params[3] = c[3];
        color[0] = c[0];
        color[1] = c[1];
        color[2] = c[2];
        color[3] = c[3];
    }
}
