package github.micheanl.mcgltf;

import java.nio.ByteBuffer;
import org.joml.Matrix4f;
import org.joml.Vector3f;

final class Geometry {
    static final int NORMAL = 3 * Float.BYTES;
    static final int UV = NORMAL + 3 * Float.BYTES;
    static final int TANGENT = UV + 2 * Float.BYTES;
    static final int SECONDARY_UV = TANGENT + 4 * Float.BYTES;
    static final int COLOR = SECONDARY_UV + 2 * Float.BYTES;
    static final int STRIDE = COLOR + 4 * Short.BYTES;
    static final int MATRIX_SIZE = 16 * Float.BYTES;

    private Geometry() {}

    static Vector3f vector(ByteBuffer data, int offset, Vector3f target) {
        return target.set(data.getFloat(offset), data.getFloat(offset + 4), data.getFloat(offset + 8));
    }

    static Matrix4f matrix(ByteBuffer data, int offset, Matrix4f target) {
        return target.set(offset, data);
    }
}
