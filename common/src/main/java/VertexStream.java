package github.micheanl.mcgltf;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

public interface VertexStream {
    int STRIDE = 36;
    int MAX_STRIDE = 56;
    int MIN_ALLOCATION = 4096;

    int entityStride();

    default long entityKey() {
        int stride = entityStride();
        return stride == STRIDE ? -1 : (long) stride << 48 | ShaderPacks.entityState();
    }

    int completedVertices();

    void appendQuads(byte[] source);

    void copyQuads(int start, byte[] destination);

    interface Storage {
        boolean containsVertices(long end, int bytes, int extra);
    }

    interface Recorder {
        void capture(Cache batch);
    }

    interface Recorded {
        void bind(Cache batch, long revision);
        Cache batch();
    }

    interface Resident {
        void close();
    }

    final class Cache {
        private Resident resident;
        private boolean retired;
        private final Matrix4f transform = new Matrix4f();
        private final Matrix3f normal = new Matrix3f();
        private final int count;
        private byte[] data;
        private long entity = Long.MIN_VALUE;
        private long revision;
        private boolean ready;
        private boolean stable;

        Cache(int count) {
            this.count = count;
        }

        void retire() {
            retired = true;
            replace(null);
        }

        public void replace(Resident next) {
            if (resident != null) {
                resident.close();
            }
            resident = next;
        }

        public Resident resident() { return resident; }
        public long revision() { return revision; }
        boolean retired() { return retired; }

        public boolean accepts(long version, int vertices) {
            return !retired && revision == version && vertices == count && (revision == 1 || stable);
        }

        boolean matches(long key, PoseStack.Pose pose) {
            return key == entity && transform.equals(pose.pose()) && normal.equals(pose.normal());
        }

        byte[] lookup(VertexStream stream, PoseStack.Pose pose) {
            long key = stream.entityKey();
            stable = matches(key, pose);
            if (!stable) {
                revision++;
                transform.set(pose.pose());
                normal.set(pose.normal());
                entity = key;
                ready = false;
            }
            return ready ? data : null;
        }

        void record(VertexStream stream, int start) {
            if (count >= 512 && stable && stream.completedVertices() - start == count) {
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
