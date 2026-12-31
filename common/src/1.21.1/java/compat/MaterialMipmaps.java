package github.micheanl.mcgltf.compat;

import com.mojang.blaze3d.systems.RenderSystem;
import github.micheanl.mcgltf.ShaderFormat;
import github.micheanl.mcgltf.resources.Identifiers;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import net.irisshaders.iris.pbr.texture.PBRTextureManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL45C;

public final class MaterialMipmaps {
    private record Chain(int normal, int specular, ShaderFormat format, MipmapFilter.Levels levels) {}

    private static final Map<Integer, ShaderFormat> TRACKED = new HashMap<>();
    private static final Map<Integer, Chain> CHAINS = new HashMap<>();
    private static final Map<Integer, Integer> SINGLES = new HashMap<>();
    private static MipmapFilter filter;
    private static boolean filtering;

    private MaterialMipmaps() {}

    public static void prepare(int texture, int kind) {
        if (texture <= 0 || !GL.getCapabilities().OpenGL45) return;
        var existing = SINGLES.get(texture);
        if (existing == null || existing != kind) {
            if (filter == null) filter = loadFilter();
            var content = MipmapFilter.Content.values()[kind];
            if (filter.generateSingle(texture, content)) {
                SINGLES.put(texture, kind);
                filter(texture, true);
            }
        } else {
            filter(texture, true);
        }
    }

    public static void track(TextureManager manager, String id, ShaderFormat format) {
        int color = texture(manager.getTexture(Identifiers.parse(id)));
        if (color > 0) TRACKED.put(color, format);
    }

    public static void bind(int color, ShaderFormat format) {
        if (color <= 0 || filtering || !GL.getCapabilities().OpenGL45) return;
        TRACKED.put(color, format);
        Iris.bind(color, format);
    }

    public static void onBind(int color, AbstractTexture normal, AbstractTexture specular) {
        if (color <= 0 || filtering) return;
        var format = TRACKED.get(color);
        if (format == null || !GL.getCapabilities().OpenGL45) return;
        apply(color, texture(normal), texture(specular), format);
    }

    private static void apply(int color, int normal, int specular, ShaderFormat format) {
        filtering = true;
        try {
            var chain = CHAINS.get(color);
            if (chain == null || chain.normal != normal || chain.specular != specular || chain.format != format) {
                if (filter == null) filter = loadFilter();
                var levels = filter.generate(color, normal, specular, format == ShaderFormat.LAB_PBR);
                chain = new Chain(normal, specular, format, levels);
                CHAINS.put(color, chain);
            }
            if (chain.levels.color()) filter(color, true);
            if (chain.levels.normal()) filter(normal, true);
            if (chain.levels.specular()) filter(specular, format != ShaderFormat.LAB_PBR);
        } finally {
            filtering = false;
        }
    }

    private static int texture(AbstractTexture texture) {
        return texture instanceof SimpleTexture ? texture.getId() : 0;
    }

    private static void filter(int texture, boolean linear) {
        GL45C.glTextureParameteri(texture, GL45C.GL_TEXTURE_MIN_FILTER,
                linear ? GL45C.GL_LINEAR_MIPMAP_LINEAR : GL45C.GL_NEAREST_MIPMAP_NEAREST);
        GL45C.glTextureParameteri(texture, GL45C.GL_TEXTURE_MAG_FILTER, linear ? GL45C.GL_LINEAR : GL45C.GL_NEAREST);
    }

    private static MipmapFilter loadFilter() {
        RenderSystem.assertOnRenderThread();
        var id = Identifiers.create("shaders/compute/mipmap.comp");
        try (var stream = Minecraft.getInstance().getResourceManager().open(id)) {
            return new MipmapFilter(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static void forget(int texture) {
        TRACKED.remove(texture);
        CHAINS.remove(texture);
        SINGLES.remove(texture);
    }

    public static void clear() {
        CHAINS.clear();
        SINGLES.clear();
    }

    public static void release() {
        TRACKED.clear();
        CHAINS.clear();
        SINGLES.clear();
        if (filter != null) {
            filter.close();
            filter = null;
        }
    }

    private static final class Iris {
        static void bind(int color, ShaderFormat format) {
            var holder = PBRTextureManager.INSTANCE.getOrLoadHolder(color);
            if (holder != null) apply(color, texture(holder.normalTexture()), texture(holder.specularTexture()), format);
        }
    }
}
