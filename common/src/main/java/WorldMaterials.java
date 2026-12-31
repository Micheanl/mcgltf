package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import github.micheanl.mcgltf.compat.IrisInstances;
import github.micheanl.mcgltf.compat.WorldEnvironment;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3d;

public final class WorldMaterials {
    interface Casters {
        void submit(RenderContext context, ModelRenderer.Draw draw);
    }

    private static Supplier<Casters> shadowSource = () -> null;
    private static WorldMaterials world;
    private static Runnable pending;
    private static int nesting;
    private final ShaderPacks.Environment environment;
    private final List<ModelRenderer.Draw> opaque = new ArrayList<>();
    private final List<Pane> transparent = new ArrayList<>();
    private Illuminant sky;
    private Matrix4f view;
    private Casters casters;
    private Optional<ShaderPacks.ShadowMap> shadow = Optional.empty();

    private WorldMaterials(ShaderPacks.Environment environment) {
        this.environment = environment;
    }

    public static void begin() {
        if (nesting++ != 0) return;
        var settings = ShaderPacks.environment();
        if (ShaderPacks.active() && settings.materials() != ShaderPacks.Materials.PACK && SceneBuffers.available()) {
            world = new WorldMaterials(settings);
        }
    }

    static boolean available() {
        return world != null && nesting == 1 && !ShaderPacks.auxiliaryPass();
    }

    public static void retainView() {
        if (world != null && nesting == 1) world.view = new Matrix4f(RenderSystem.getModelViewStack());
    }

    static boolean allSurfaces() {
        return world != null && world.environment.materials() == ShaderPacks.Materials.PHYSICAL;
    }

    static void shadowSource(Supplier<Casters> source) { shadowSource = source; }

    static Casters casters() {
        return world != null && nesting == 1 ? world.casters : null;
    }

    static LayeredMaterial material(Textures.Texture<int[]> atlas, Material surface) {
        if (world.sky == null) {
            world.sky = SkyLight.current();
            world.shadow = ShaderPacks.shadowMap();
            world.casters = shadowSource.get();
        }
        var program = surface.blended() ? MaterialProgram.TRANSMISSION : MaterialProgram.LAYERED;
        return new LayeredMaterial(atlas, program, world.environment, world.sky, world.shadow);
    }

    static void submit(ModelRenderer.Draw draw, RenderContext context) {
        draw.texture().retain();
        if (draw.pose().program() == MaterialProgram.TRANSMISSION) {
            world.project(draw, context);
        } else {
            world.opaque.add(draw);
        }
    }

    public static void finish() {
        if (nesting == 0 || --nesting != 0) return;
        var frame = world;
        world = null;
        if (frame == null || frame.opaque.isEmpty() && frame.transparent.isEmpty()) return;
        if (frame.view == null) {
            ShaderLoader.composite(frame::flush);
            return;
        }
        var stack = RenderSystem.getModelViewStack();
        stack.pushMatrix();
        try {
            stack.set(frame.view);
            ShaderLoader.composite(frame::flush);
        } finally {
            stack.popMatrix();
        }
    }

    static void reset() {
        world = null;
        nesting = 0;
        pending = null;
    }

    public static void release() {
        reset();
        MeshShader.releaseShared();
        WorldEnvironment.release();
        IrisInstances.release();
        SceneBuffers.release();
    }

    static void defer(Runnable action) { pending = action; }

    public static void composite() {
        var action = pending;
        pending = null;
        if (action != null) action.run();
    }

    private void project(ModelRenderer.Draw draw, RenderContext context) {
        var instance = draw.instance();
        instance.measure();
        var batch = instance.batches.get(draw.batchIndex());
        var view = new Matrix4d(RenderSystem.getModelViewStack()).mul(context.poses().last().pose());
        var placement = new Matrix4f();
        var transform = new Matrix4d();
        var low = new Vector3d();
        var high = new Vector3d();
        var copies = draw.copies();
        for (int row = 0; row < copies.count(); row++) {
            int index = copies.indices() == null ? row : copies.indices()[row];
            Geometry.matrix(batch.transforms(), index * Geometry.MATRIX_SIZE, placement);
            batch.bounds(view.mul(placement, transform), low, high);
            transparent.add(Pane.project(draw, row, low, high));
        }
    }

    private void flush() {
        if (!opaque.isEmpty()) submit(opaque);
        if (transparent.isEmpty()) return;
        if (transparent.size() == 1) {
            submit(List.of(transparent.getFirst().draw));
            return;
        }
        transparent.sort(Comparator.comparingDouble(Pane::depth).reversed());
        int[] depths = new int[Pane.GRID * Pane.GRID];
        var layers = new ArrayList<IdentityHashMap<ModelRenderer.Draw, IntArrayList>>();
        for (var pane : transparent) {
            int layer = pane.reserve(depths);
            if (layer == layers.size()) layers.add(new IdentityHashMap<>());
            layers.get(layer).computeIfAbsent(pane.draw, ignored -> new IntArrayList()).add(pane.row);
        }
        var draws = new ArrayList<ModelRenderer.Draw>();
        for (var layer : layers) {
            draws.clear();
            layer.forEach((draw, rows) -> draws.add(rows.size() == draw.copies().count()
                    ? draw : draw.subset(rows.toIntArray())));
            submit(draws);
        }
    }

    private static void submit(List<ModelRenderer.Draw> draws) {
        SceneBuffers.capture();
        try {
            for (var draw : draws) {
                if (draw.rows() != null) Instancing.configure(draw.pose().layer().type(), draw.rows().instances());
            }
            MaterialLayers.submit(draws);
        } finally {
            for (var draw : draws) {
                if (draw.rows() != null) Instancing.configure(draw.pose().layer().type(), draw.copies().count());
            }
        }
    }

    // A monotonic projection of camera slopes keeps the grid independent of FOV and aspect ratio.
    // A shared tile can add a dependency, but disjoint tile ranges cannot hide an overlap.
    private record Pane(ModelRenderer.Draw draw, int row, double depth, int left, int bottom, int right, int top) {
        static final int GRID = 64;

        static int tile(double value, double distance) {
            double slope = value / (distance + Math.abs(value));
            return Math.clamp((int) ((slope + 1) * (GRID / 2)), 0, GRID - 1);
        }

        static Pane project(ModelRenderer.Draw draw, int row, Vector3d min, Vector3d max) {
            double near = -max.z;
            double far = -min.z;
            double depth = (near + far) * 0.5;
            if (near <= 0) return new Pane(draw, row, depth, 0, 0, GRID - 1, GRID - 1);
            return new Pane(draw, row, depth, tile(min.x, min.x < 0 ? near : far), tile(min.y, min.y < 0 ? near : far),
                    tile(max.x, max.x > 0 ? near : far), tile(max.y, max.y > 0 ? near : far));
        }

        int reserve(int[] depths) {
            int layer = 0;
            for (int y = bottom; y <= top; y++) {
                for (int x = left; x <= right; x++) layer = Math.max(layer, depths[y * GRID + x]);
            }
            for (int y = bottom; y <= top; y++) {
                Arrays.fill(depths, y * GRID + left, y * GRID + right + 1, layer + 1);
            }
            return layer;
        }
    }
}
