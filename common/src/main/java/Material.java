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
        ANISOTROPY, DIFFUSE_TRANSMISSION, DIFFUSE_TRANSMISSION_COLOR, SPECULAR_GLOSSINESS, RETROREFLECTION
    }

    public record TextureMap(int texture, int uvSet, float offsetU, float offsetV,
                             float scaleU, float scaleV, float rotation) {}

    static final int FACTORS = 56;
    static final int MAP_SIZE = 8;
    static final int SIZE = (FACTORS + MAP_SIZE * Channel.values().length) * Float.BYTES;

    private final String name;
    private final float[] values = new float[SIZE / Float.BYTES];

    Material(String name, ByteBuffer surfaces, int index) {
        this.name = name;
        surfaces.asFloatBuffer().get(index * values.length, values);
    }

    public String name() { return name; }
    public Vector4f baseColor() { return new Vector4f(values[0], values[1], values[2], values[3]); }
    public Vector3f emissive() { return color(4); }
    public float emissiveStrength() { return values[7]; }
    public float metallic() { return values[8]; }
    public float roughness() { return values[9]; }
    public float normalScale() { return values[10]; }
    public float occlusionStrength() { return values[11]; }
    public float alphaCutoff() { return values[12]; }
    public AlphaMode alphaMode() { return AlphaMode.values()[(int) values[13]]; }
    public boolean isDoubleSided() { return values[14] != 0; }
    public boolean isUnlit() { return values[15] != 0; }
    public float clearcoat() { return values[16]; }
    public float clearcoatRoughness() { return values[17]; }
    public float clearcoatNormalScale() { return values[18]; }
    public float indexOfRefraction() { return values[19]; }
    public Vector3f sheenColor() { return color(20); }
    public float sheenRoughness() { return values[23]; }
    public Vector3f specularColor() { return color(24); }
    public float specular() { return values[27]; }
    public Vector3f attenuationColor() { return color(28); }
    public float attenuationDistance() { return values[31]; }
    public float transmission() { return values[32]; }
    public float thickness() { return values[33]; }
    public float dispersion() { return values[34]; }
    public float retroreflection() { return values[35]; }
    public float iridescence() { return values[36]; }
    public float iridescenceIor() { return values[37]; }
    public float iridescenceThicknessMinimum() { return values[38]; }
    public float iridescenceThicknessMaximum() { return values[39]; }
    public float anisotropyStrength() { return values[40]; }
    public float anisotropyRotation() { return values[41]; }
    public float scatterStrength() { return values[42]; }
    public float diffuseTransmission() { return values[43]; }
    public Vector3f diffuseTransmissionColor() { return color(44); }
    public boolean usesSpecularGlossiness() { return values[47] != 0; }
    public Vector3f specularGlossinessColor() { return color(48); }
    public float glossiness() { return values[51]; }
    public Vector3f scatterColor() { return color(52); }

    private Vector3f color(int at) {
        return new Vector3f(values[at], values[at + 1], values[at + 2]);
    }

    public Optional<TextureMap> texture(Channel channel) {
        int offset = FACTORS + MAP_SIZE * channel.ordinal();
        int texture = (int) values[offset + 6];
        if (texture < 0) {
            return Optional.empty();
        }
        return Optional.of(new TextureMap(texture, (int) values[offset + 5],
                values[offset], values[offset + 1], values[offset + 2], values[offset + 3], values[offset + 4]));
    }
}
