package github.micheanl.mcgltf;

import github.micheanl.mcgltf.compat.RyoamicLight;
import github.micheanl.mcgltf.compat.SodiumLight;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

public final class WorldLighting {
    public interface Sources extends AutoCloseable {
        void update(Matrix4dc modelToWorld);
        @Override void close();
    }

    private static final Set<String> MOVING_LIGHTS = Set.of(
            "lambdynlights", "lambdynlights_runtime", "sodiumdynamiclights", "sodium_dynamic_lights", "ryoamiclights", "lucent");
    private static volatile BooleanSupplier dynamic = () -> false;
    private static volatile LightEmitter.Factory provider;

    static void initialize(Predicate<String> loaded) {
        dynamic = MOVING_LIGHTS.stream().anyMatch(loaded) ? () -> true : () -> false;
    }

    static void connect(Predicate<String> loaded, BiPredicate<String, String> atLeast) {
        if (provider != null || loaded.test("lambdynlights") || loaded.test("lambdynlights_runtime")) return;
        if (atLeast.test(SodiumLight.ID, SodiumLight.MINIMUM)) {
            if (!loaded.test("lucent") && !loaded.test(RyoamicLight.ID)) dynamic = SodiumLight::active;
            install(SodiumLight::create);
        } else if (atLeast.test(RyoamicLight.ID, RyoamicLight.MINIMUM)) {
            if (!loaded.test("lucent")) dynamic = RyoamicLight::active;
            install(RyoamicLight::create);
        }
    }

    static void install(LightEmitter.Factory lights) {
        provider = lights;
        invalidate();
    }

    public static boolean supportsEmitters() { return provider != null; }

    public static Optional<Sources> attach(Level level, ModelInstance model, Matrix4dc modelToWorld,
                                           ToDoubleFunction<ModelInstance.Light> luminance) {
        var lights = provider;
        return lights == null ? Optional.empty() : attach(level, model, modelToWorld, luminance, lights);
    }

    public static Optional<Sources> attach(Level level, ModelInstance model, Matrix4dc modelToWorld,
                                           ToDoubleFunction<ModelInstance.Light> luminance, LightEmitter.Factory factory) {
        var client = Minecraft.getInstance();
        if (!client.isSameThread()) throw new IllegalStateException("Attach lights on the client thread");
        if (level == null || level != client.level || model.isClosed()) return Optional.empty();
        var sources = new PunctualLights(model, Objects.requireNonNull(luminance));
        try {
            if (!sources.bind(level, Objects.requireNonNull(factory))) return Optional.empty();
            sources.update(modelToWorld);
            return Optional.of(sources);
        } catch (RuntimeException | Error failure) {
            try {
                sources.close();
            } catch (RuntimeException cleanup) {
                if (cleanup != failure) failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private static final int CHANNEL = 0xff;
    private static final int SKY = Byte.SIZE;
    private static final int SHADE = 2 * Byte.SIZE;

    private static final AtomicLong CHUNKS = new AtomicLong();
    private static final AtomicLongArray COLUMNS = new AtomicLongArray(1 << (3 * SectionPos.SECTION_BITS));

    private static int column(int x, int z) {
        return (Integer.rotateLeft(x, SectionPos.SECTION_BITS) ^ z) & (COLUMNS.length() - 1);
    }

    public static void invalidate(int x, int z) {
        COLUMNS.incrementAndGet(column(x, z));
    }

    public static void blockChanged(int x, int z) {
        invalidate(x, z);
        Occlusion.invalidate();
    }

    public static void invalidate() {
        Occlusion.invalidate();
        CHUNKS.incrementAndGet();
    }

    // Colliding columns can cause a refresh, but never hide an update.
    private static long revision(BlockPos from, BlockPos to) {
        int x0 = SectionPos.blockToSectionCoord(from.getX());
        int x1 = SectionPos.blockToSectionCoord(to.getX());
        int z0 = SectionPos.blockToSectionCoord(from.getZ());
        int z1 = SectionPos.blockToSectionCoord(to.getZ());
        long version = CHUNKS.get();
        if ((long) (x1 - x0 + 1) * (z1 - z0 + 1) > COLUMNS.length()) {
            for (int i = 0; i < COLUMNS.length(); i++) {
                version += COLUMNS.get(i);
            }
        } else {
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    version += COLUMNS.get(column(x, z));
                }
            }
        }
        return version;
    }

    static final class Cache {
        private record Region(BlockPos from, BlockPos to) {}
        private record Entry(long revision, long pose, WorldLighting lighting) {}

        private HashMap<Region, Entry> regions = new HashMap<>();
        private HashMap<Region, Entry> previous = new HashMap<>();
        private final Matrix4d placement = new Matrix4d();
        private WeakReference<Level> level = new WeakReference<>(null);
        private boolean occlusion;
        private boolean moving;
        private LightSources sources;
        private int limit;
        private long frame = -1;
        private long pose;
        long captures;

        void begin(Level world, Matrix4dc transform, int samples) {
            long current = TextureResources.frame();
            var client = Minecraft.getInstance();
            boolean ao = client.options.ambientOcclusion().get();
            var snapshot = LightSources.current(world);
            boolean external = world != client.level || dynamic.getAsBoolean()
                    || LightSources.transientLights();
            if (current != frame) {
                var reuse = previous;
                previous = regions;
                regions = reuse;
                regions.clear();
            }
            if (!placement.equals(transform)) {
                placement.set(transform);
                pose++;
            }
            if (level.get() != world || occlusion != ao || limit != samples
                    || !snapshot.equals(sources) || external != moving || (external && current != frame)) {
                previous.clear();
                regions.clear();
                if (level.get() != world) level = new WeakReference<>(world);
                sources = snapshot;
                moving = external;
                occlusion = ao;
                limit = samples;
            }
            frame = current;
        }

        WorldLighting sample(Level world, BlockPos from, BlockPos to) {
            var key = new Region(from, to);
            long version = revision(from, to);
            var entry = regions.get(key);
            if (entry == null) {
                entry = previous.get(key);
            }
            if (entry == null || entry.revision != version) {
                var lighting = capture(world, from, to, placement, limit, sources.palette());
                entry = new Entry(version, pose, lighting);
                captures++;
            } else if (entry.pose != pose) {
                entry = new Entry(version, pose, entry.lighting.reposition(from, to, placement));
            }
            regions.put(key, entry);
            return entry.lighting;
        }
    }

    private final int width;
    private final int height;
    private final int depth;
    private final Matrix4f modelToGrid;
    private final int[] values;
    private final int[] colors;

    private WorldLighting(int width, int height, int depth, Matrix4f modelToGrid, int[] values, int[] colors) {
        this.width = width;
        this.height = height;
        this.depth = depth;
        this.modelToGrid = modelToGrid;
        this.values = values;
        this.colors = colors;
    }

    public static int sample(Level level, BlockPos position) {
        return Lightmap.sample(level, position, level.getBlockState(position));
    }

    public static WorldLighting capture(Level level, AABB worldBounds, Matrix4dc modelToWorld) {
        var from = BlockPos.containing(worldBounds.minX - 0.5, worldBounds.minY - 0.5, worldBounds.minZ - 0.5);
        var to = BlockPos.containing(worldBounds.maxX + 0.5, worldBounds.maxY + 0.5, worldBounds.maxZ + 0.5);
        return capture(level, from, to, modelToWorld);
    }

    // Capture on the level thread. Queued geometry must never query a changing world.
    public static WorldLighting capture(Level level, BlockPos from, BlockPos to, Matrix4dc modelToWorld) {
        return capture(level, from, to, modelToWorld, Integer.MAX_VALUE / Integer.BYTES);
    }

    public static WorldLighting capture(Level level, BlockPos from, BlockPos to, Matrix4dc modelToWorld, int maxSamples) {
        return capture(level, from, to, modelToWorld, maxSamples, LightSources.current(level).palette());
    }

    private static WorldLighting capture(Level level, BlockPos from, BlockPos to, Matrix4dc modelToWorld,
                                         int maxSamples, LightSources.Palette palette) {
        boolean occlusion = Minecraft.getInstance().options.ambientOcclusion().get();
        return volume(from, to, modelToWorld, maxSamples, position -> {
            var state = level.getBlockState(position);
            int light = Lightmap.sample(level, position, state);
            float shade = occlusion ? state.getShadeBrightness(level, position) : 1;
            return cell(light, shade);
        }, palette, true);
    }

    public static int pack(int block, int sky) {
        return Lightmap.pack(Math.clamp(block, 0, Level.MAX_BRIGHTNESS), Math.clamp(sky, 0, Level.MAX_BRIGHTNESS));
    }

    public static WorldLighting capture(BlockPos from, BlockPos to, Matrix4dc modelToWorld, int maxSamples,
                                        ToIntFunction<BlockPos> sampler) {
        return volume(from, to, modelToWorld, maxSamples, pos -> cell(sampler.applyAsInt(pos), 1), null, false);
    }

    private static int cell(int light, float shade) {
        return (light & CHANNEL) | (light >>> SKY & CHANNEL << SKY)
                | Math.clamp(Math.round(shade * CHANNEL), 0, CHANNEL) << SHADE;
    }

    private static WorldLighting volume(BlockPos from, BlockPos to, Matrix4dc modelToWorld, int maxSamples,
                                        ToIntFunction<BlockPos> cells, LightSources.Palette palette, boolean profile) {
        if (maxSamples < 8) {
            throw new IllegalArgumentException("Sampling must accommodate the corners of a light volume");
        }
        if (!modelToWorld.isFinite() || !modelToWorld.isAffine()) {
            throw new IllegalArgumentException("Expected a finite affine model transform");
        }
        int sizeX = extent(from.getX(), to.getX());
        int sizeY = extent(from.getY(), to.getY());
        int sizeZ = extent(from.getZ(), to.getZ());
        int width = sizeX;
        int height = sizeY;
        int depth = sizeZ;
        while ((long) width * height > maxSamples / depth) {
            if (width >= height && width >= depth) {
                width = 1 + width / 2;
            } else if (height >= depth) {
                height = 1 + height / 2;
            } else {
                depth = 1 + depth / 2;
            }
        }
        int count = width * height * depth;
        if (profile) Profiling.current().incrementCounter("mcgltf.lightSamples", count);
        int[] values = null;
        int[] colors = null;
        int first = 0;
        var cursor = new BlockPos.MutableBlockPos();
        int index = 0;
        for (int z = 0; z < depth; z++) {
            int blockZ = from.getZ() + coordinate(z, sizeZ, depth);
            for (int y = 0; y < height; y++) {
                int blockY = from.getY() + coordinate(y, sizeY, height);
                for (int x = 0; x < width; x++) {
                    cursor.set(from.getX() + coordinate(x, sizeX, width), blockY, blockZ);
                    int cell = cells.applyAsInt(cursor);
                    if (palette != null) {
                        int rgb = palette.color(cursor);
                        if (colors == null && rgb != LightSources.WHITE) {
                            colors = new int[count];
                            Arrays.fill(colors, 0, index, LightSources.WHITE);
                        }
                        if (colors != null) colors[index] = rgb;
                    }
                    if (index == 0) {
                        first = cell;
                    } else if (values == null && cell != first) {
                        values = new int[count];
                        Arrays.fill(values, 0, index, first);
                    }
                    if (values != null) {
                        values[index] = cell;
                    }
                    index++;
                }
            }
        }
        if (values == null && colors == null) {
            return new WorldLighting(1, 1, 1, new Matrix4f(), new int[]{first}, null);
        }
        if (values == null) {
            values = new int[count];
            Arrays.fill(values, first);
        }
        var grid = gridTransform(from, to, modelToWorld, width, height, depth);
        return new WorldLighting(width, height, depth, grid, values, colors);
    }

    private WorldLighting reposition(BlockPos from, BlockPos to, Matrix4dc transform) {
        if (values.length == 1) return this;
        var grid = gridTransform(from, to, transform, width, height, depth);
        return new WorldLighting(width, height, depth, grid, values, colors);
    }

    private static Matrix4f gridTransform(BlockPos from, BlockPos to, Matrix4dc transform, int width, int height, int depth) {
        var relative = new Matrix4d().translation(0.5, 0.5, 0.5)
                .scale(scale(width, extent(from.getX(), to.getX())), scale(height, extent(from.getY(), to.getY())),
                        scale(depth, extent(from.getZ(), to.getZ())))
                .translate(-0.5 - from.getX(), -0.5 - from.getY(), -0.5 - from.getZ()).mul(transform);
        return new Matrix4f().set(relative);
    }

    private static int coordinate(int index, int size, int samples) {
        if (size == samples) {
            return index;
        }
        return (int) (((long) index * (size - 1) + (samples - 1) / 2) / (samples - 1));
    }

    private static double scale(int samples, int size) {
        return samples == size ? 1 : (samples - 1.0) / (size - 1.0);
    }

    private static int extent(int first, int last) {
        if (first > last) {
            throw new IllegalArgumentException("Light bounds must be ordered");
        }
        return Math.toIntExact((long) last - first + 1);
    }

    public int lightAt(Vector3fc modelPosition) {
        var point = modelToGrid.transformPosition(modelPosition, new Vector3f());
        int x = Math.clamp((int) point.x(), 0, width - 1);
        int y = Math.clamp((int) point.y(), 0, height - 1);
        int z = Math.clamp((int) point.z(), 0, depth - 1);
        return light(values[(z * height + y) * width + x]);
    }

    public int smoothLightAt(Vector3fc modelPosition) {
        return light(sampleGrid(modelToGrid.transformPosition(modelPosition, new Vector3f())));
    }

    static boolean same(WorldLighting[] a, WorldLighting[] b) {
        if (a == b) return true;
        if (a == null || b == null || a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) {
            if (!a[i].matches(b[i])) return false;
        }
        return true;
    }

    boolean matches(WorldLighting other) {
        return other != null && sameTransform(other) && sameCells(other);
    }

    boolean sameTransform(WorldLighting other) {
        return this == other || modelToGrid.equals(other.modelToGrid);
    }

    boolean sameCells(WorldLighting other) {
        return this == other || width == other.width && height == other.height && depth == other.depth
                && Arrays.equals(values, other.values) && Arrays.equals(colors, other.colors);
    }

    void writeTransform(ByteBuffer data, int offset) {
        modelToGrid.get(offset, data);
    }

    boolean uniform() { return colors == null && values.length == 1 && values[0] >>> SHADE == CHANNEL; }
    int first() { return light(values[0]); }

    int compactLight(Matrix4fc local, Vector3fc center, Matrix4f scratch, Vector3f point) {
        if (uniform()) return first();
        if (colors != null || (!ShaderPacks.active() && (width > 4 || height > 4 || depth > 4))) return -1;
        if (values.length == 1) return first();
        modelToGrid.mul(local, scratch).transformPosition(center, point);
        return light(sampleGrid(point));
    }

    static int light(int cell) {
        return (cell & CHANNEL) | (cell & CHANNEL << SKY) << SKY;
    }

    int shade(int color, int cell, Vector3fc point) {
        if (colors != null) {
            int block = cell & CHANNEL;
            int sky = cell >>> SKY & CHANNEL;
            float weight = block == 0 ? 0 : (float) block / (block + sky);
            int tint = interpolate(point, colors);
            int result = color & 0xff000000;
            for (int shift = 0; shift <= SHADE; shift += Byte.SIZE) {
                float fraction = (tint >>> shift & CHANNEL) / (float) CHANNEL;
                result |= Math.round((color >>> shift & CHANNEL) * (1 + weight * (fraction - 1))) << shift;
            }
            color = result;
        }
        int shade = cell >>> SHADE;
        if (shade == CHANNEL) {
            return color;
        }
        int r = (color >>> 16 & CHANNEL) * shade / CHANNEL;
        int g = (color >>> 8 & CHANNEL) * shade / CHANNEL;
        int b = (color & CHANNEL) * shade / CHANNEL;
        return (color & 0xff000000) | r << 16 | g << 8 | b;
    }

    int sampleGrid(Vector3fc point) {
        return interpolate(point, values);
    }

    private int interpolate(Vector3fc point, int[] data) {
        float x = Math.clamp(point.x() - 0.5f, 0, width - 1);
        float y = Math.clamp(point.y() - 0.5f, 0, height - 1);
        float z = Math.clamp(point.z() - 0.5f, 0, depth - 1);
        int start = ((int) z * height + (int) y) * width + (int) x;
        int dx = x < width - 1 ? 1 : 0;
        int dy = y < height - 1 ? width : 0;
        int dz = z < depth - 1 ? width * height : 0;
        float u = x - (int) x;
        float v = y - (int) y;
        float w = z - (int) z;
        int result = 0;
        for (int shift = 0; shift <= SHADE; shift += Byte.SIZE) {
            float near = plane(data, start, dx, dy, u, v, shift);
            float far = plane(data, start + dz, dx, dy, u, v, shift);
            result |= Math.round(near + w * (far - near)) << shift;
        }
        return result;
    }

    private static float plane(int[] data, int start, int dx, int dy, float u, float v, int shift) {
        int a = data[start] >>> shift & CHANNEL;
        int b = data[start + dx] >>> shift & CHANNEL;
        int c = data[start + dy] >>> shift & CHANNEL;
        int d = data[start + dx + dy] >>> shift & CHANNEL;
        float low = a + u * (b - a);
        return low + v * (c + u * (d - c) - low);
    }

    void transform(Matrix4fc local, Matrix4f output) {
        modelToGrid.mul(local, output);
    }

    int vectors() {
        return values.length == 1 && colors == null ? 0 : Math.ceilDiv(values.length, 4) * (colors == null ? 1 : 2);
    }

    void write(ByteBuffer data, int header, int start) {
        data.position(header);
        if (values.length == 1 && colors == null) {
            int cell = values[0];
            data.putFloat(0).putFloat(cell & CHANNEL).putFloat(cell >>> SKY & CHANNEL).putFloat(cell >>> SHADE);
            return;
        }
        data.putFloat(width).putFloat(height).putFloat(depth).putFloat(colors == null ? start : -start);
        int offset = start * 4 * Float.BYTES;
        data.position(offset);
        for (int cell : values) data.putFloat(cell);
        if (colors != null) {
            data.position(offset + Math.ceilDiv(values.length, 4) * 4 * Float.BYTES);
            for (int rgb : colors) data.putFloat(rgb);
        }
    }
}
