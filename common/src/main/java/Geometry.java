package github.micheanl.mcgltf;

import java.nio.ByteBuffer;
import org.joml.Matrix4f;
import org.joml.Vector3f;

final class Geometry {
    static final int VERTEX_SIZE = 64;
    static final int MATRIX_SIZE = 64;
    static final int NORMAL = 12;
    static final int UV = 24;
    static final int TANGENT = 32;
    static final int SECONDARY_UV = 48;
    static final int COLOR = 56;

    private Geometry() {}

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
