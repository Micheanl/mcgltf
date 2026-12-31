package github.micheanl.mcgltf;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Optional;

record LayeredMaterial(Textures.Texture<int[]> atlas, MaterialProgram program,
                       ShaderPacks.Environment environment, Illuminant sky, Optional<ShaderPacks.ShadowMap> shadow) {
    static final int BYTES = Material.LAYER_BYTES + Illuminant.BYTES + 4 * Float.BYTES + Geometry.MATRIX_SIZE;
    static final int UV_SETS = 8;

    LayerTextures inputs(String mesh, String pose, String lighting, boolean cull) {
        String color = atlas.path;
        String probe = environment.probe().map(ShaderPacks.Probe::texture).orElse(color);
        String irradiance = environment.probe().flatMap(ShaderPacks.Probe::irradiance).orElse(probe);
        String depth = shadow.map(ShaderPacks.ShadowMap::texture).orElse(SceneBuffers.DEPTH);
        var maps = List.of(probe, SceneBuffers.COLOR, SceneBuffers.DEPTH, "textures/lighting/ggx.png", depth, irradiance);
        return new LayerTextures(color, mesh, pose, lighting, maps, cull, false, program);
    }

    void write(ByteBuffer target, Material surface, Model.Mesh mesh) {
        surface.writeLayers(target, mesh, atlas.state());
        sky.write(target, environment);
        var map = shadow.orElse(null);
        target.putFloat(map == null ? 0 : map.reversed() ? -1 : 1);
        target.putFloat(map == null ? 0 : map.bias()).putFloat(map == null ? 0 : map.radius());
        target.putFloat(environment.probe().flatMap(ShaderPacks.Probe::irradiance).isPresent() ? 1 : 0);
        if (map != null) map.write(target);
    }
}
