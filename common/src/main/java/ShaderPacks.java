package github.micheanl.mcgltf;

import github.micheanl.mcgltf.resources.Identifiers;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.pbr.format.TextureFormatLoader;
import net.irisshaders.iris.shadows.ShadowRenderer;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.uniforms.CelestialUniforms;
import net.irisshaders.iris.vertices.IrisVertexFormats;
import org.joml.Matrix3f;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

public final class ShaderPacks {
    public enum Materials { PACK, EXTENSIONS, PHYSICAL }
    public enum Encoding { SRGB, LINEAR }

    // A latitude-longitude texture already registered with Minecraft's texture manager.
    public record Probe(String texture, Optional<String> irradiance, float intensity, float rotation, Encoding encoding) {
        public Probe(String texture, float intensity, float rotation, Encoding encoding) {
            this(texture, Optional.empty(), intensity, rotation, encoding);
        }

        public Probe {
            texture = Identifiers.parse(texture).toString();
            irradiance = irradiance.map(name -> Identifiers.parse(name).toString());
            Objects.requireNonNull(encoding);
            if (!Float.isFinite(intensity) || intensity < 0 || !Float.isFinite(rotation)) {
                throw new IllegalArgumentException("Invalid environment probe");
            }
        }
    }

    // After the perspective divide, viewToTexture maps camera space to normalized (u, v, depth).
    public record ShadowMap(String texture, Matrix4fc viewToTexture, boolean reversed, float bias, float radius) {
        public ShadowMap {
            texture = Identifiers.parse(texture).toString();
            viewToTexture = new Matrix4f(viewToTexture);
            if (!viewToTexture.isFinite() || !Float.isFinite(bias) || bias < 0 || !Float.isFinite(radius) || radius < 0) {
                throw new IllegalArgumentException("Invalid shadow projection or filter");
            }
        }

        @Override
        public Matrix4fc viewToTexture() { return new Matrix4f(viewToTexture); }

        void write(ByteBuffer target) {
            viewToTexture.get(target.position(), target);
        }
    }

    public record Environment(Materials materials, Encoding scene, Optional<Probe> probe) {
        public static final Environment DEFAULT = new Environment(Materials.EXTENSIONS, Encoding.SRGB, Optional.empty());

        public Environment {
            Objects.requireNonNull(materials);
            Objects.requireNonNull(scene);
            Objects.requireNonNull(probe);
        }
    }

    public record Surface(Material material, ShaderFormat format, String color, String normal, String specular,
                          Map<Material.Channel, String> textures) {
        public Surface { textures = Map.copyOf(textures); }

        public Vector3f refractiveIndices(Vector3f result) {
            float index = material.indexOfRefraction();
            float spread = (index - 1) * material.dispersion() * 0.025f;
            return result.set(Math.max(1, index - spread), index, index + spread);
        }

        public Matrix3f refract(Vector3fc incident, Vector3fc normal, Matrix3f result) {
            var indices = refractiveIndices(new Vector3f());
            var ray = incident.normalize(new Vector3f());
            var axis = normal.normalize(new Vector3f());
            if (!ray.isFinite() || !axis.isFinite()) throw new IllegalArgumentException("Invalid refraction directions");
            float dot = Math.clamp(ray.dot(axis), -1, 1);
            boolean exiting = dot > 0;
            if (exiting) axis.negate();
            float cosine = Math.abs(dot);
            var direction = new Vector3f();
            for (int i = 0; i < 3; i++) {
                float index = indices.get(i);
                float ratio = exiting ? index : 1 / index;
                float k = 1 - ratio * ratio * (1 - cosine * cosine);
                if (k < 0) direction.zero();
                else direction.set(ray).mul(ratio).fma(ratio * cosine - (float) Math.sqrt(k), axis);
                result.setColumn(i, direction);
            }
            return result;
        }

        public Vector3f transmittance(float distance, Vector3f result) {
            if (distance < 0 || !Float.isFinite(distance)) throw new IllegalArgumentException("Invalid optical path length");
            float density = material.attenuationDistance();
            if (distance == 0 || density == Float.MAX_VALUE) return result.set(1);
            double exponent = distance / (double) density;
            var tint = material.attenuationColor();
            return result.set((float) Math.pow(tint.x, exponent), (float) Math.pow(tint.y, exponent),
                    (float) Math.pow(tint.z, exponent));
        }
    }

    record Adapter(BooleanSupplier enabled, int channels, Function<Surface, RenderLayers> layers) {}
    private static final CopyOnWriteArrayList<Adapter> MATERIALS = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<Supplier<Optional<ShadowMap>>> SHADOWS = new CopyOnWriteArrayList<>();
    private static volatile boolean iris;
    private static volatile boolean formatRegistry;
    private static volatile BooleanSupplier status = () -> false;
    private static volatile Environment environment = Environment.DEFAULT;

    private ShaderPacks() {}

    public static void initialize(Predicate<String> loaded) {
        initialize(loaded, false);
    }

    static void initialize(Predicate<String> loaded, boolean modernFormats) {
        WorldLighting.initialize(loaded);
        iris = loaded.test("iris");
        formatRegistry = iris && modernFormats;
        status = ShaderLoader.status(loaded);
    }

    public static void register(BooleanSupplier enabled) {
        status = Objects.requireNonNull(enabled);
    }

    public static void environment(Environment value) {
        environment = Objects.requireNonNull(value);
    }

    public static Environment environment() {
        return environment;
    }

    public static Scene.Subscription shadows(Supplier<Optional<ShadowMap>> source) {
        SHADOWS.add(Objects.requireNonNull(source));
        return () -> SHADOWS.remove(source);
    }

    static Optional<ShadowMap> shadowMap() {
        for (var source : SHADOWS) {
            var map = source.get();
            if (map.isPresent()) return map;
        }
        return Optional.empty();
    }

    static boolean auxiliaryPass() {
        return shadowPass() || iris && ShaderLoader.handActive();
    }

    public static boolean shadowPass() {
        return iris && IrisApi.getInstance().isRenderingShadowPass();
    }

    static double shadowDensity(Matrix4dc placement, Matrix4fc local) {
        if (!shadowPass()) return Double.NaN;
        var projection = ShadowRenderer.PROJECTION;
        int resolution = ShadowRenderer.RESOLUTION;
        if (projection == null || !projection.isAffine() || resolution <= 0) return Double.NaN;
        var basis = placement.mul(local, new Matrix4d());
        double xx = basis.m00() * basis.m00() + basis.m01() * basis.m01() + basis.m02() * basis.m02();
        double yy = basis.m10() * basis.m10() + basis.m11() * basis.m11() + basis.m12() * basis.m12();
        double zz = basis.m20() * basis.m20() + basis.m21() * basis.m21() + basis.m22() * basis.m22();
        double xy = Math.abs(basis.m00() * basis.m10() + basis.m01() * basis.m11() + basis.m02() * basis.m12());
        double xz = Math.abs(basis.m00() * basis.m20() + basis.m01() * basis.m21() + basis.m02() * basis.m22());
        double yz = Math.abs(basis.m10() * basis.m20() + basis.m11() * basis.m21() + basis.m12() * basis.m22());
        double stretch = Math.max(xx + xy + xz, Math.max(yy + xy + yz, zz + xz + yz));
        double x = projection.m00() * projection.m00() + projection.m10() * projection.m10() + projection.m20() * projection.m20();
        double y = projection.m01() * projection.m01() + projection.m11() * projection.m11() + projection.m21() * projection.m21();
        return 0.5 * resolution * Math.sqrt(stretch * Math.max(x, y));
    }

    static boolean celestialLight(Vector3f direction) {
        if (!iris) return false;
        var api = IrisApi.getInstance();
        if (!api.isShaderPackInUse()) return false;
        var position = new CelestialUniforms(api.getSunPathRotation()).getShadowLightPositionInWorldSpace();
        direction.set(position.x, position.y, position.z);
        if (!direction.isFinite() || direction.lengthSquared() == 0) return false;
        direction.normalize();
        return true;
    }

    public static Scene.Subscription materials(Set<Material.Channel> channels, Function<Surface, RenderLayers> factory) {
        return materials(() -> true, channels, factory);
    }

    public static Scene.Subscription materials(BooleanSupplier enabled, Set<Material.Channel> channels,
                                               Function<Surface, RenderLayers> factory) {
        int mask = 0;
        for (var channel : channels) mask |= 1 << channel.ordinal();
        var adapter = new Adapter(Objects.requireNonNull(enabled), mask, Objects.requireNonNull(factory));
        MATERIALS.add(adapter);
        return () -> MATERIALS.removeIf(item -> item == adapter);
    }

    static Adapter adapter() {
        for (var adapter : MATERIALS) if (adapter.enabled.getAsBoolean()) return adapter;
        return null;
    }

    public static boolean isEntityFormat(Object format) {
        return iris && format == IrisVertexFormats.ENTITY;
    }

    static long entityState() {
        var state = CapturedRenderingState.INSTANCE;
        return (state.getCurrentRenderedEntity() & 0xffffL)
                | (state.getCurrentRenderedBlockEntity() & 0xffffL) << 16
                | (state.getCurrentRenderedItem() & 0xffffL) << 32;
    }

    public static boolean active() {
        return status.getAsBoolean();
    }

    static boolean irisActive() {
        return iris && IrisApi.getInstance().isShaderPackInUse();
    }

    public static ShaderFormat format() {
        return formatRegistry && active() ? Formats.current() : ShaderFormat.LAB_PBR;
    }

    private static final class Formats {
        static ShaderFormat current() {
            var format = TextureFormatLoader.getFormat();
            return format != null && "old-pbr".equalsIgnoreCase(format.name()) ? ShaderFormat.OLD_PBR : ShaderFormat.LAB_PBR;
        }
    }
}
