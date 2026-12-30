package github.micheanl.mcgltf;

import java.nio.ByteBuffer;
import org.joml.Matrix4f;
import org.joml.Vector3f;

final class Geometry {
    // Rust exports a 64-byte vertex. Java uses word offsets for the hot loop.
    static final int WORDS = 16;
    static final int NORMAL = 3;
    static final int UV = 6;
    static final int SECONDARY_UV = 12;
    static final int COLOR = 14;
    static final int MATRIX_SIZE = 16 * Float.BYTES;

    private Geometry() {}

    static int[] words(ByteBuffer data) {
        var source = data.asIntBuffer();
        int[] result = new int[source.remaining()];
        source.get(result);
        return result;
    }

    static Vector3f vector(int[] data, int offset, Vector3f target) {
        return target.set(Float.intBitsToFloat(data[offset]), Float.intBitsToFloat(data[offset + 1]),
                Float.intBitsToFloat(data[offset + 2]));
    }

    static Vector3f vector(ByteBuffer data, int offset, Vector3f target) {
        return target.set(data.getFloat(offset), data.getFloat(offset + 4), data.getFloat(offset + 8));
    }

    static Matrix4f matrix(ByteBuffer data, int offset, Matrix4f target) {
        return target.set(
                data.getFloat(offset), data.getFloat(offset + 4), data.getFloat(offset + 8), data.getFloat(offset + 12),
                data.getFloat(offset + 16), data.getFloat(offset + 20), data.getFloat(offset + 24), data.getFloat(offset + 28),
                data.getFloat(offset + 32), data.getFloat(offset + 36), data.getFloat(offset + 40), data.getFloat(offset + 44),
                data.getFloat(offset + 48), data.getFloat(offset + 52), data.getFloat(offset + 56), data.getFloat(offset + 60));
    }
}
