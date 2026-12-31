package github.micheanl.mcgltf;

import java.nio.ByteBuffer;
import org.joml.Vector3f;

record Illuminant(float x, float y, float z, float visibility, float red, float green, float blue) {
    static final Illuminant DARK = new Illuminant(0, 1, 0, 0, 0, 0, 0);
    static final int BYTES = 12 * Float.BYTES;

    static Illuminant sky(float sun, float moon, float visibility, int color) {
        return sky(sun, moon, visibility, ((color >> 16) & 255) / 255f,
                ((color >> 8) & 255) / 255f, (color & 255) / 255f);
    }

    static Illuminant sky(float sun, float moon, float visibility, float red, float green, float blue) {
        var direction = new Vector3f();
        if (!ShaderPacks.celestialLight(direction)) {
            float body = Math.cos(sun) >= Math.cos(moon) ? sun : moon;
            direction.set((float) -Math.sin(body), (float) Math.cos(body), 0);
        }
        return new Illuminant(direction.x, direction.y, direction.z, visibility, red, green, blue);
    }

    void write(ByteBuffer data, ShaderPacks.Environment environment) {
        data.putFloat(x).putFloat(y).putFloat(z).putFloat(visibility);
        data.putFloat(red).putFloat(green).putFloat(blue).putFloat(0);
        var probe = environment.probe().orElse(null);
        data.putFloat(probe == null ? 0 : probe.intensity());
        data.putFloat(probe == null ? 0 : probe.rotation());
        data.putFloat(probe != null && probe.encoding() == ShaderPacks.Encoding.LINEAR ? 1 : 0);
        data.putFloat(environment.scene() == ShaderPacks.Encoding.LINEAR ? 1 : 0);
    }
}
