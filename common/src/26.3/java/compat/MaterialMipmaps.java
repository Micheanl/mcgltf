package github.micheanl.mcgltf.compat;

import github.micheanl.mcgltf.ShaderFormat;
import net.minecraft.client.renderer.texture.TextureManager;

public final class MaterialMipmaps {
    private MaterialMipmaps() {}

    public static void track(TextureManager manager, String path, ShaderFormat format) {}

    public static void release() {}
}
