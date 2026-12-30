package github.micheanl.mcgltf;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

public interface VertexStream {
    int STRIDE = 36;
    int MAX_STRIDE = 56;

    int entityStride();

    int completedVertices();

    void appendQuads(byte[] source);

    void copyQuads(int start, byte[] destination);

    interface Storage {
        boolean containsVertices(long end, int bytes, int extra);
    }

    final class Cache {
        private final Matrix4f transform = new Matrix4f();
        private final Matrix3f normal = new Matrix3f();
        private final int count;
        private byte[] data;
        private long entity = Long.MIN_VALUE;
        private boolean ready;
        private boolean stable;

        Cache(int count) {
            this.count = count;
        }

        byte[] lookup(VertexStream stream, PoseStack.Pose pose) {
            int stride = stream.entityStride();
            long key = stride == STRIDE ? -1 : (long) stride << 48 | ShaderPacks.entityState();
            stable = key == entity && transform.equals(pose.pose()) && normal.equals(pose.normal());
            if (!stable) {
                transform.set(pose.pose());
                normal.set(pose.normal());
                entity = key;
                ready = false;
            }
            return ready ? data : null;
        }

        void record(VertexStream stream, int start) {
            if (stable && stream.completedVertices() - start == count) {
                int stride = stream.entityStride();
                int size = (stride == STRIDE ? count : count - 4) * stride;
                if (data == null || data.length != size) {
                    data = new byte[size];
                }
                stream.copyQuads(start, data);
                ready = true;
            }
        }
    }
}
