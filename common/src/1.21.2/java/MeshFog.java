package github.micheanl.mcgltf;

import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.systems.RenderSystem;

final class MeshFog {
    private MeshFog() {}

    static void read(float[] params, float[] color) {
        var fog = RenderSystem.getShaderFog();
        params[0] = fog.start();
        params[1] = fog.end();
        params[2] = fog.shape() == FogShape.CYLINDER ? 1 : 0;
        params[3] = fog.alpha();
        color[0] = fog.red();
        color[1] = fog.green();
        color[2] = fog.blue();
        color[3] = fog.alpha();
    }
}
