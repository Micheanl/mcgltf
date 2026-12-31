package github.micheanl.mcgltf;

import java.nio.ByteBuffer;
import java.util.Optional;
import org.joml.Vector3f;
import org.joml.Vector4f;

public final class Material {
    public enum AlphaMode {
        OPAQUE,
        MASK,
        BLEND
    }

    public enum Channel {
        BASE_COLOR, METALLIC_ROUGHNESS, NORMAL, OCCLUSION, EMISSIVE,
        CLEARCOAT, CLEARCOAT_ROUGHNESS, CLEARCOAT_NORMAL, SHEEN_COLOR, SHEEN_ROUGHNESS,
        SPECULAR, SPECULAR_COLOR, TRANSMISSION, THICKNESS, IRIDESCENCE, IRIDESCENCE_THICKNESS,
        ANISOTROPY, DIFFUSE_TRANSMISSION, DIFFUSE_TRANSMISSION_COLOR, SPECULAR_GLOSSINESS, RETROREFLECTION,
        SCATTER_STRENGTH, MULTISCATTER_COLOR
    }

    public record TextureMap(int texture, int uvSet, float offsetU, float offsetV,
                             float scaleU, float scaleV, float rotation) {}

    static final int FACTORS = 56;
    static final int MAP_SIZE = 8;
    private static final Channel[] CHANNELS = Channel.values();
    static final int SIZE = (FACTORS + MAP_SIZE * CHANNELS.length) * Float.BYTES;
    static final int LAYER_BYTES = SIZE + CHANNELS.length * 4 * Float.BYTES;

    private static final int EMISSION = 4;
    private static final int ANGLE = 4 * Float.BYTES;
    private static final int UV = 5 * Float.BYTES;
    private static final int TEXTURE = 6 * Float.BYTES;
    private static final int SAMPLING = 7 * Float.BYTES;
    private static final AlphaMode[] MODES = AlphaMode.values();
    static final int EFFECT_BYTES = (12 + 3 * MAP_SIZE) * Float.BYTES;

    private final String name;
    private final ByteBuffer fields;
    private final int base;

    Material(String name, ByteBuffer fields, int index) {
        this.name = name;
        this.fields = fields;
        base = index * SIZE;
    }

    Material snapshot() {
        var copy = ByteBuffer.allocate(SIZE).order(fields.order());
        return new Material(name, copy.put(0, fields, base, SIZE), 0);
    }

    private float factor(int index) { return fields.getFloat(base + index * Float.BYTES); }
    int base() { return base; }
    float alpha() { return factor(3); }
    float transmissionWeight() { return isUnlit() ? 0 : transmission(); }

    public String name() { return name; }
    public Vector4f baseColor() { return new Vector4f(factor(0), factor(1), factor(2), factor(3)); }
    public Vector3f emissive() { return color(4); }
    public float emissiveStrength() { return factor(7); }
    public float metallic() { return factor(8); }
    public float roughness() { return factor(9); }
    public float normalScale() { return factor(10); }
    public float occlusionStrength() { return factor(11); }
    public float alphaCutoff() { return factor(12); }
    public AlphaMode alphaMode() { return MODES[(int) factor(13)]; }
    public boolean isDoubleSided() { return factor(14) != 0; }
    public boolean isUnlit() { return factor(15) != 0; }
    public float clearcoat() { return factor(16); }
    public float clearcoatRoughness() { return factor(17); }
    public float clearcoatNormalScale() { return factor(18); }
    public float indexOfRefraction() { return factor(19); }
    public Vector3f sheenColor() { return color(20); }
    public float sheenRoughness() { return factor(23); }
    public Vector3f specularColor() { return color(24); }
    public float specular() { return factor(27); }
    public Vector3f attenuationColor() { return color(28); }
    public float attenuationDistance() { return factor(31); }
    public float transmission() { return factor(32); }
    public float thickness() { return factor(33); }
    public float dispersion() { return factor(34); }
    public float retroreflection() { return factor(35); }
    public float iridescence() { return factor(36); }
    public float iridescenceIor() { return factor(37); }
    public float iridescenceThicknessMinimum() { return factor(38); }
    public float iridescenceThicknessMaximum() { return factor(39); }
    public float anisotropyStrength() { return factor(40); }
    public float anisotropyRotation() { return factor(41); }
    public float scatterStrength() { return factor(42); }
    public float diffuseTransmission() { return factor(43); }
    public Vector3f diffuseTransmissionColor() { return color(44); }
    public boolean usesSpecularGlossiness() { return factor(47) != 0; }
    public Vector3f specularGlossinessColor() { return color(48); }
    public float glossiness() { return factor(51); }
    public Vector3f scatterColor() { return color(52); }
    public float scatterAnisotropy() { return factor(55); }

    private Vector3f color(int at) {
        return new Vector3f(factor(at), factor(at + 1), factor(at + 2));
    }

    public Optional<TextureMap> texture(Channel channel) {
        int texture = textureIndex(channel);
        if (texture < 0) {
            return Optional.empty();
        }
        return Optional.of(coordinates(channel));
    }

    TextureMap coordinates(Channel channel) {
        int offset = map(channel);
        return new TextureMap(textureIndex(channel), (int) fields.getFloat(offset + UV), fields.getFloat(offset),
                fields.getFloat(offset + 4), fields.getFloat(offset + 8), fields.getFloat(offset + 12),
                fields.getFloat(offset + ANGLE));
    }

    boolean blended() { return alphaMode() == AlphaMode.BLEND || transmissionWeight() > 0; }

    boolean layered() {
        return transmission() > 0 || diffuseTransmission() > 0 || scatterStrength() > 0 || clearcoat() > 0
                || anisotropyStrength() > 0 || iridescence() > 0 || retroreflection() > 0
                || usesSpecularGlossiness() || indexOfRefraction() != 1.5f || specular() != 1
                || factor(24) != 1 || factor(25) != 1 || factor(26) != 1
                || textureIndex(Channel.SPECULAR) >= 0 || textureIndex(Channel.SPECULAR_COLOR) >= 0
                || factor(20) > 0 || factor(21) > 0 || factor(22) > 0;
    }

    int channels() {
        int mask = 0;
        for (var channel : CHANNELS) {
            if (textureIndex(channel) >= 0) mask |= 1 << channel.ordinal();
        }
        return mask;
    }

    boolean emits() {
        return !isUnlit() && emissiveStrength() > 0
                && (factor(EMISSION) > 0 || factor(EMISSION + 1) > 0 || factor(EMISSION + 2) > 0);
    }

    boolean occluded() {
        return !isUnlit() && occlusionStrength() > 0 && textureIndex(Channel.OCCLUSION) >= 0;
    }

    boolean needsShading() {
        return isUnlit() || alphaMode() != AlphaMode.OPAQUE || transmissionWeight() > 0 || emits() || occluded();
    }

    boolean usesSecondaryCoordinates() {
        return secondary(Channel.BASE_COLOR) || emits() && secondary(Channel.EMISSIVE)
                || transmissionWeight() > 0 && secondary(Channel.TRANSMISSION)
                || occluded() && secondary(Channel.OCCLUSION);
    }

    private boolean secondary(Channel channel) {
        return fields.getFloat(map(channel) + UV) != 0;
    }

    boolean hasParameters() {
        return needsShading() || factor(0) != 1 || factor(1) != 1 || factor(2) != 1;
    }

    boolean sharesCoordinates(int other) {
        int current = map(Channel.BASE_COLOR);
        int previous = current - base + other;
        return fields.getLong(previous) == fields.getLong(current)
                && fields.getLong(previous + 8) == fields.getLong(current + 8)
                && fields.getLong(previous + ANGLE) == fields.getLong(current + ANGLE)
                && fields.getFloat(previous + SAMPLING) == fields.getFloat(current + SAMPLING);
    }

    float tint(int component, boolean emission) {
        return emission ? factor(EMISSION + component) * emissiveStrength() : factor(component);
    }

    private int map(Channel channel) {
        return base + (FACTORS + MAP_SIZE * channel.ordinal()) * Float.BYTES;
    }

    int textureIndex(Channel channel) {
        return (int) fields.getFloat(map(channel) + TEXTURE);
    }

    private float sampling(Channel channel) {
        return fields.getFloat(map(channel) + SAMPLING);
    }

    void writeTransform(ByteBuffer data, Channel channel, boolean enabled, Model.Mesh mesh) {
        int offset = map(channel);
        float angle = fields.getFloat(offset + ANGLE);
        int start = data.position();
        data.put(start, fields, offset, ANGLE).position(start + ANGLE);
        data.putFloat((float) Math.sin(angle)).putFloat((float) Math.cos(angle));
        data.putFloat(mesh.slot((int) fields.getFloat(offset + UV))).putFloat(enabled ? sampling(channel) : 0);
    }

    void writeEffects(ByteBuffer data, Model.Mesh mesh, int node) {
        var mode = alphaMode();
        int seed = (31 * (name.hashCode() + base) + node) & 0x00ff_ffff;
        data.putFloat(mode.ordinal()).putFloat(mode == AlphaMode.MASK ? alphaCutoff() : seed);
        data.putFloat(transmissionWeight()).putFloat(occlusionStrength());
        if (emits()) {
            data.putFloat(tint(0, true)).putFloat(tint(1, true)).putFloat(tint(2, true));
        } else {
            data.putFloat(0).putFloat(0).putFloat(0);
        }
        data.putFloat(isUnlit() ? 1 : 0);
        writeTransform(data, Channel.EMISSIVE, emits(), mesh);
        writeTransform(data, Channel.TRANSMISSION, transmissionWeight() > 0, mesh);
        writeTransform(data, Channel.OCCLUSION, occluded(), mesh);
        data.put(data.position(), fields, base, 4 * Float.BYTES);
    }

    void writeLayers(ByteBuffer target, Model.Mesh mesh, int[] regions) {
        int start = target.position();
        target.put(start, fields, base, FACTORS * Float.BYTES).position(start + FACTORS * Float.BYTES);
        int next = 0;
        for (var channel : CHANNELS) {
            writeTransform(target, channel, textureIndex(channel) >= 0, mesh);
            for (int i = 0; i < 4; i++) target.putFloat(regions[next++]);
        }
    }
}
